# Pilotage de la plateforme CRM (Windows PowerShell 5.1 ou PowerShell 7). Équivalent Linux : crm.sh.
param(
    [Parameter(Position = 0)][string]$Command = 'help',
    [Parameter(Position = 1)][string]$Argument
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
Set-Location $PSScriptRoot

$Cluster = 'crm'
$Context = "kind-$Cluster"
$Url = 'http://localhost:8080'
$Services = 'customer-service', 'opportunity-service', 'notification-service', 'analytics-service', 'web-ui'
$StableTag = '1.0.0'
$CanaryService = 'opportunity-service'
$CanaryTag = '2.0.0'

$Versions = @{}
Get-Content platform/versions.env | Where-Object { $_ -match '^([A-Z_]+)="(.*)"$' } | ForEach-Object {
    $Versions[$Matches[1]] = $Matches[2]
}

function Write-Step([string]$Text) { Write-Host "`n==> $Text" -ForegroundColor Magenta }

function Stop-Script([string]$Message) {
    Write-Host "Erreur : $Message" -ForegroundColor Red
    exit 1
}

# Exécute un programme externe et s'arrête s'il échoue. PowerShell 5.1 ne le fait pas de lui-même.
function Invoke-Tool {
    $tool, $rest = $args
    & $tool @rest
    if ($LASTEXITCODE -ne 0) { Stop-Script "$tool $($rest -join ' ') (code $LASTEXITCODE)" }
}

# Vrai si la commande réussit ; ses messages sont masqués.
function Test-Tool {
    $tool, $rest = $args
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    & $tool @rest *> $null
    $ErrorActionPreference = $previous
    return $LASTEXITCODE -eq 0
}

# Contexte toujours explicite : impossible d'agir par erreur sur un autre cluster.
function Invoke-Kubectl { Invoke-Tool kubectl '--context' $Context @args }
function Invoke-Helm { Invoke-Tool helm '--kube-context' $Context @args }

function Show-Usage {
    Write-Host @'
Usage : .\crm.ps1 <commande>

  up           Installe tout : cluster, Istio, Dapr, observabilité, données, services
  deploy       Reconstruit les images et redéploie les services
  status       État des Pods, des autoscalers et du canary
  demo         Crée un client et une opportunité, puis suit les événements
  load         Lance la montée en charge (8 minutes)
  canary <n>   Envoie n % du trafic opportunités vers la v2, puis mesure la répartition
  promote      Fait de la v2 la version stable
  rollback     Retire la v2 et renvoie tout le trafic vers la version stable
  down         Supprime le cluster et toutes ses données
'@
}

function Assert-Tools {
    Write-Step 'Vérification des outils'
    foreach ($tool in 'docker', 'kind', 'kubectl', 'helm') {
        if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
            Stop-Script "$tool est introuvable (voir README, section Prérequis)"
        }
    }
    if (-not (Test-Tool docker info)) { Stop-Script 'Docker ne répond pas : démarrez Docker Desktop puis relancez' }
    $gib = [math]::Floor([double](docker info --format '{{.MemTotal}}') / 1GB)
    if ($gib -lt 9) {
        Write-Warning "Docker dispose de $gib Go. 10 Go sont conseillés (voir README, section Prérequis)."
    }
}

function New-Cluster {
    Write-Step "Cluster Kubernetes ($Cluster)"
    if (Test-Tool kubectl config get-contexts $Context) {
        if (Test-Tool kubectl --context $Context get nodes) { Write-Host 'Déjà créé.'; return }
        Stop-Script "le cluster $Cluster existe mais ne répond pas. Lancez « .\crm.ps1 down » puis « up »"
    }
    Invoke-Tool kind create cluster '--config' platform/kind/cluster.yaml '--wait' 180s
}

function Install-Chart([string]$Release, [string]$Chart, [string]$Repo, [string]$Version, [string]$Namespace, [string[]]$Options) {
    Invoke-Helm upgrade '--install' $Release $Chart '--repo' $Repo '--version' $Version `
        '--namespace' $Namespace '--wait' '--timeout' 20m @Options
}

function New-Password {
    $bytes = New-Object byte[] 24
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    $random.GetBytes($bytes)
    $random.Dispose()
    return ([BitConverter]::ToString($bytes) -replace '-', '').ToLower()
}

function Install-Platform {
    $istio = 'https://blob.istio.io/istio-release/charts'
    Invoke-Kubectl apply '-f' platform/namespaces.yaml

    Write-Step 'Metrics Server (requis par les autoscalers)'
    Install-Chart metrics-server metrics-server 'https://kubernetes-sigs.github.io/metrics-server/' `
        $Versions.METRICS_SERVER_VERSION kube-system @('-f', 'platform/metrics-server-values.yaml')

    Write-Step "Istio $($Versions.ISTIO_VERSION)"
    Install-Chart istio-base base $istio $Versions.ISTIO_VERSION istio-system @('--set', 'defaultRevision=default')
    Install-Chart istiod istiod $istio $Versions.ISTIO_VERSION istio-system @('-f', 'platform/istio/istiod-values.yaml')
    Install-Chart istio-ingressgateway gateway $istio $Versions.ISTIO_VERSION istio-ingress `
        @('-f', 'platform/istio/gateway-values.yaml')

    Write-Step "Dapr $($Versions.DAPR_VERSION)"
    Install-Chart dapr dapr 'https://dapr.github.io/helm-charts/' $Versions.DAPR_VERSION dapr-system `
        @('-f', 'platform/dapr/values.yaml')

    Write-Step 'Prometheus, Grafana, Jaeger et Kiali'
    if (-not (Test-Tool kubectl --context $Context -n observability get secret grafana-admin)) {
        Invoke-Kubectl '-n' observability create secret generic grafana-admin `
            '--from-literal=username=admin' "--from-literal=password=$(New-Password)"
    }
    Install-Chart kps kube-prometheus-stack 'https://prometheus-community.github.io/helm-charts' `
        $Versions.KUBE_PROMETHEUS_STACK_VERSION observability `
        @('-f', 'platform/observability/kube-prometheus-stack-values.yaml')
    Invoke-Kubectl apply '-k' platform/observability
    Invoke-Kubectl '-n' observability rollout status deployment/jaeger '--timeout=5m'
    Install-Chart kiali kiali-server 'https://kiali.org/helm-charts' $Versions.KIALI_VERSION istio-system `
        @('-f', 'platform/observability/kiali-values.yaml')
    Invoke-Kubectl apply '-f' platform/istio/mesh.yaml
}

function Build-Image([string]$Service, [string]$Tag) {
    # --provenance=false : sans attestation, kind sait charger l'image quel que soit le moteur Docker.
    Invoke-Tool docker build '--provenance=false' '--build-arg' "APP_VERSION=$Tag" '-t' "crm/${Service}:$Tag" "services/$Service"
}

function Publish-Images {
    Write-Step 'Construction des images'
    foreach ($service in $Services) { Build-Image $service $StableTag }
    Build-Image $CanaryService $CanaryTag

    Write-Step 'Chargement des images dans le cluster'
    $images = @($Services | ForEach-Object { "crm/${_}:$StableTag" }) + "crm/${CanaryService}:$CanaryTag"
    Invoke-Tool kind load docker-image '--name' $Cluster @images
}

function Install-Data {
    Write-Step 'Bases PostgreSQL, Kafka, RabbitMQ, Redis'
    Invoke-Helm upgrade '--install' crm-data charts/crm-data '-n' crm-data '--wait' '--timeout' 20m
}

function Install-Services {
    Write-Step 'Composants Dapr et microservices'
    $existed = Test-Tool helm --kube-context $Context status crm -n crm
    Invoke-Helm upgrade '--install' crm-dapr charts/crm-dapr '-n' crm
    Invoke-Helm upgrade '--install' crm charts/crm '-n' crm '-f' charts/crm/values-local.yaml '--wait' '--timeout' 20m
    if ($existed) {
        # Mêmes étiquettes d'image : seul un redémarrage fait prendre en compte les nouvelles images.
        Invoke-Kubectl '-n' crm rollout restart deployment
        Invoke-Kubectl '-n' crm rollout status deployment '--timeout=10m'
    }
}

function Show-Status {
    Invoke-Kubectl get pods '-n' crm-data
    Write-Host
    Invoke-Kubectl get pods '-n' crm '-L' 'track,version'
    Write-Host
    Invoke-Kubectl get hpa '-n' crm
    Write-Host
    Invoke-Helm get notes crm '-n' crm
}

# Appel de l'API en UTF-8 explicite : PowerShell 5.1 utiliserait sinon Latin-1.
function Invoke-Api([string]$Method, [string]$Path, $Body) {
    $request = @{ Method = $Method; Uri = "$Url/api/v1$Path"; UseBasicParsing = $true }
    if ($Body) {
        $request.ContentType = 'application/json; charset=utf-8'
        $request.Body = [Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Compress))
    }
    try {
        $response = Invoke-WebRequest @request
    } catch {
        Stop-Script "$Method $Path a échoué : $($_.Exception.Message) $($_.ErrorDetails.Message)"
    }
    return [Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()) | ConvertFrom-Json
}

function Start-Demo {
    $stamp = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()

    Write-Step "1. Création d'un client"
    $customer = Invoke-Api POST /customers @{
        name = "Atlas Conseil $stamp"; email = "contact-$stamp@atlas.test"; company = 'Atlas'; segment = 'ENTERPRISE'
    }
    $customer | Format-List id, name, email, status | Out-Host

    Write-Step "2. Ouverture d'une opportunité (appel REST synchrone vers le service clients)"
    $opportunity = Invoke-Api POST /opportunities @{
        title = "Migration cloud $stamp"; customerId = $customer.id
        ownerName = 'Sara Alami'; ownerEmail = 'sara@crm.test'; amount = 80000
    }
    $opportunity | Format-List id, title, customerName, amount, stage | Out-Host

    Write-Step "3. Progression dans le pipeline jusqu'à la signature"
    foreach ($stage in 'QUALIFICATION', 'PROPOSAL', 'NEGOTIATION', 'WON') {
        $null = Invoke-Api PATCH "/opportunities/$($opportunity.id)/stage" @{ stage = $stage }
        Write-Host $stage
        Start-Sleep -Seconds 1
    }

    Write-Step '4. Propagation des événements (Kafka, puis RabbitMQ)'
    foreach ($attempt in 1..30) {
        $mails = @((Invoke-Api GET "/notifications?recipient=$($customer.email)").items)
        if (@($mails | Where-Object status -eq 'SENT').Count -ge 2) {
            Write-Host "Envoyés au client après environ $attempt s :"
            $mails | Format-Table subject, status, attempts -AutoSize | Out-Host
            Write-Host 'Indicateurs à jour :'
            Invoke-Api GET /analytics/summary | Format-List | Out-Host
            Write-Host "Application $Url   E-mails http://mail.localhost:8080   Traces http://jaeger.localhost:8080"
            return
        }
        Start-Sleep -Seconds 1
    }
    Stop-Script 'Les notifications ne sont pas arrivées en 30 s (voir README, section Dépannage)'
}

function Start-Load {
    Write-Step 'Montée en charge : suivez Grafana (http://grafana.localhost:8080/d/crm-overview)'
    Invoke-Kubectl '-n' loadtest delete job k6 '--ignore-not-found'
    Invoke-Kubectl apply '-k' tests/load
    Invoke-Kubectl '-n' loadtest wait '--for=condition=Ready' pod '-l' job-name=k6 '--timeout=3m'
    do {
        Start-Sleep -Seconds 20
        Write-Host (Get-Date -Format HH:mm:ss)
        Invoke-Kubectl get hpa '-n' crm '--no-headers'
        $running = kubectl --context $Context -n loadtest get job k6 -o 'jsonpath={.status.active}'
    } while ($running -eq '1')
    Invoke-Kubectl '-n' loadtest logs job/k6
    if (-not (Test-Tool kubectl --context $Context -n loadtest wait '--for=condition=Complete' job/k6 '--timeout=30s')) {
        Stop-Script "Un seuil du test de charge n'est pas respecté (voir le résumé ci-dessus)"
    }
}

function Test-Canary { Test-Tool kubectl --context $Context -n crm get deployment "$CanaryService-canary" }

function Set-Release([string[]]$Values) {
    $options = foreach ($value in $Values) { '--set'; $value }
    Invoke-Helm upgrade crm charts/crm '-n' crm '--reuse-values' '--wait' '--timeout' 8m @options | Out-Null
}

function Set-Canary([string]$Weight) {
    if ($Weight -notmatch '^\d{1,3}$' -or [int]$Weight -gt 100) {
        Stop-Script 'indiquez un pourcentage entre 0 et 100, par exemple : .\crm.ps1 canary 10'
    }
    if (-not (Test-Canary)) {
        Write-Step "Démarrage de la version $CanaryTag, encore sans trafic"
        Set-Release 'canary.enabled=true', 'canary.weight=0'
    }
    Write-Step "$Weight % du trafic vers la version $CanaryTag"
    Set-Release 'canary.enabled=true', "canary.weight=$Weight"
    Measure-Versions
}

function Measure-Versions {
    Write-Step 'Versions ayant répondu à 100 requêtes'
    Start-Sleep -Seconds 3
    1..100 | ForEach-Object {
        try {
            $response = Invoke-WebRequest "$Url/api/v1/opportunities?size=1" -UseBasicParsing
            "version $($response.Headers['X-Service-Version'])"
        } catch {
            "erreur : $($_.Exception.Message)"
        }
    } | Group-Object | Sort-Object Name | Format-Table Count, Name -AutoSize | Out-Host
}

function Complete-Canary {
    if (-not (Test-Canary)) { Stop-Script 'aucun canary en cours' }
    Write-Step 'Tout le trafic vers le canary, pendant que la version stable est remplacée'
    Set-Release 'canary.weight=100'
    Set-Release "services.$CanaryService.tag=$CanaryTag", "services.$CanaryService.version=v2"
    Write-Step "Retour sur la version stable, désormais $CanaryTag, puis retrait du canary"
    Set-Release 'canary.weight=0'
    Set-Release 'canary.enabled=false'
    Measure-Versions
}

function Undo-Canary {
    Write-Step 'Tout le trafic vers la version stable, puis retrait du canary'
    Set-Release 'canary.weight=0'
    Set-Release 'canary.enabled=false'
    Measure-Versions
}

switch ($Command) {
    'up' { Assert-Tools; New-Cluster; Install-Platform; Publish-Images; Install-Data; Install-Services; Show-Status }
    'deploy' { Assert-Tools; Publish-Images; Install-Data; Install-Services; Show-Status }
    'status' { Show-Status }
    'demo' { Start-Demo }
    'load' { Start-Load }
    'canary' { Set-Canary $Argument }
    'promote' { Complete-Canary }
    'rollback' { Undo-Canary }
    'down' {
        Write-Step "Suppression du cluster $Cluster"
        Invoke-Tool kind delete cluster '--name' $Cluster
    }
    default { Show-Usage }
}
