# CRM cloud native

Plateforme de gestion de la relation client construite en microservices et déployée sur Kubernetes. Elle gère les clients et le pipeline commercial, envoie les notifications et calcule les indicateurs de vente en temps réel.

Projet du module *Services et Administration Réseau*. Il couvre toute la chaîne : conception, conteneurisation, orchestration, réseau de services, communication événementielle, passage à l'échelle et observabilité.

| Domaine | Technologies |
|---|---|
| Services métier | Spring Boot 3.5, Java 21 |
| Services événementiels | Python 3.13, FastAPI |
| Données | PostgreSQL 17 (une base par service), Redis |
| Messagerie | Dapr, Kafka (événements), RabbitMQ (tâches) |
| Plateforme | Docker, Kubernetes (kind), Helm, Istio |
| Observabilité | Prometheus, Grafana, Kiali, Jaeger, OpenTelemetry |

**Sommaire** : [Démarrage rapide](#démarrage-rapide) · [Architecture](#architecture) · [Choix techniques](#choix-techniques) · [API](#api) · [Installation](#installation) · [Démonstration](#démonstration-pas-à-pas) · [Exploitation](#exploitation) · [Dépannage](#dépannage) · [Limites](#limites-connues)

## Démarrage rapide

Une fois les [prérequis](#prérequis) installés :

```powershell
.\crm.ps1 up
```

```powershell
.\crm.ps1 demo
```

Sous Linux, macOS ou WSL, remplacez `.\crm.ps1` par `./crm.sh` : les commandes sont les mêmes.

| Interface | Adresse |
|---|---|
| Accueil | <http://crm.localhost:8080> |
| Application | <http://crm.localhost:8080/app> |
| E-mails envoyés (Mailpit) | <http://mail.localhost:8080> |
| Grafana | <http://grafana.localhost:8080/d/crm-overview> |
| Kiali | <http://kiali.localhost:8080> |
| Jaeger | <http://jaeger.localhost:8080> |
| Prometheus | <http://prometheus.localhost:8080> |

![Page d'accueil](docs/images/accueil.png)

![Application : les indicateurs et les affaires, étape par étape](docs/images/application.png)

## Architecture

### Vue globale

Tout le trafic entre par la passerelle Istio. Les services ne partagent aucune donnée : ils se parlent par REST ou par événements.

```mermaid
flowchart TB
    user([Navigateur]) --> gw[Istio Ingress Gateway]
    gw --> ui[web-ui]
    gw --> cust[customer-service<br/>Spring Boot]
    gw --> opp[opportunity-service<br/>Spring Boot]
    gw --> notif[notification-service<br/>Python]
    gw --> ana[analytics-service<br/>Python]

    opp -- REST synchrone --> cust

    cust --> dbc[(customers)]
    opp --> dbo[(opportunities)]
    notif --> dbn[(notifications)]
    ana --> dba[(analytics)]

    cust -. publie .-> kafka{{Kafka}}
    opp -. publie .-> kafka
    kafka -. consomme .-> notif
    kafka -. consomme .-> ana
    notif <-. tâches .-> rabbit{{RabbitMQ}}
    notif --> mail[Mailpit]

    cust --> redis[(Redis)]
    ana --> redis
```

Les flèches pointillées et les accès à Redis passent par le sidecar Dapr de chaque service.

| Service | Responsabilité | Base | Publie | Consomme |
|---|---|---|---|---|
| `customer-service` | Clients : création, recherche, modification, archivage | `customers` | `customer.*` | |
| `opportunity-service` | Pipeline : étapes, historique, affaires gagnées ou perdues | `opportunities` | `opportunity.*` | |
| `notification-service` | E-mails aux clients et aux commerciaux | `notifications` | tâches d'envoi | événements, tâches |
| `analytics-service` | Indicateurs, performance par commercial, activité | `analytics` | | événements |
| `web-ui` | Page d'accueil animée (`/`) et application (`/app`) | | | |

### Flux synchrone : ouvrir une opportunité

```mermaid
sequenceDiagram
    autonumber
    actor V as Commercial
    participant G as Gateway Istio
    participant O as opportunity-service
    participant C as customer-service
    participant R as Redis (via Dapr)
    participant D as Base opportunities
    V->>G: POST /api/v1/opportunities
    G->>O: mTLS
    O->>C: GET /api/v1/customers/{id} (mTLS, reprises Istio)
    C->>R: Client en cache ?
    alt présent
        R-->>C: Client
    else absent
        C->>C: Lecture en base, puis mise en cache (60 s)
    end
    C-->>O: 200, client actif
    O->>D: Une transaction : opportunité, historique, événement (outbox)
    O-->>V: 201 Created
```

Si le client est inconnu ou archivé, la réponse est 422. Si `customer-service` ne répond pas, elle est 503 et rien n'est écrit.

### Flux asynchrone : de l'événement à l'e-mail

```mermaid
sequenceDiagram
    autonumber
    participant O as opportunity-service
    participant K as Kafka
    participant A as analytics-service
    participant N as notification-service
    participant Q as RabbitMQ
    participant M as Mailpit
    O->>O: Relais de l'outbox (toutes les 500 ms)
    O->>K: opportunity.won (via Dapr)
    par Analyse
        K->>A: Livraison
        A->>A: Mise à jour du modèle de lecture
    and Notification
        K->>N: Livraison
        N->>N: Enregistre les messages, une seule fois par événement
        N->>Q: Une tâche par e-mail
        Q->>N: Un travailleur prend la tâche
        N->>M: SMTP
        Note over N,Q: En cas d'échec, 6 reprises<br/>puis file des messages morts
    end
```

Le format des événements et les garanties de livraison sont décrits dans [docs/evenements.md](docs/evenements.md).

### Topologie Kubernetes et Istio

```mermaid
flowchart LR
    client([localhost:8080]) --> ig

    subgraph ingress[istio-ingress]
        ig[Ingress Gateway<br/>NodePort 30080]
    end

    subgraph crm[crm : microservices, mTLS strict]
        direction TB
        vs{{VirtualService<br/>routes et poids}}
        stable[opportunity-service<br/>stable v1 + HPA]
        canary[opportunity-service<br/>canary v2 + HPA]
        others[customer, notification,<br/>analytics + HPA<br/>web-ui]
        vs -- 90 % --> stable
        vs -- 10 % --> canary
        vs --> others
    end

    subgraph data[crm-data : StatefulSets, mTLS strict]
        direction TB
        pg[(4 × PostgreSQL)]
        kf[(Kafka)]
        rq[(RabbitMQ)]
        rd[(Redis)]
    end

    subgraph ctrl[Plans de contrôle]
        direction TB
        istiod[istio-system<br/>istiod, Kiali]
        dapr[dapr-system<br/>Dapr]
    end

    subgraph obs[observability]
        prom[Prometheus, Grafana, Jaeger]
    end

    ig --> vs
    crm --> data
    ctrl -. configure les sidecars .-> crm
    prom -. métriques et traces .-> crm
```

Chaque Pod applicatif contient trois conteneurs : l'application, le proxy Envoy d'Istio et le sidecar Dapr.

## Choix techniques

| Décision | Raison | Contrepartie acceptée |
|---|---|---|
| **Outbox transactionnelle** | L'événement est écrit dans la même transaction que la donnée. Une panne de Kafka retarde un événement, elle n'en perd pas. | Livraison « au moins une fois » : les consommateurs sont idempotents. |
| **Kafka et RabbitMQ** | Kafka diffuse un même événement à plusieurs services et le conserve. RabbitMQ confie chaque e-mail à un seul travailleur et gère ses reprises. | Deux courtiers à exploiter. |
| **Dapr pour la messagerie et l'état** | Le code ne connaît que les noms `crm-events`, `crm-tasks` et `crm-state`. Changer de courtier se fait dans [un fichier YAML](charts/crm-dapr/templates/dapr.yaml). | Un sidecar de plus par Pod. |
| **Istio pour les appels REST** | mTLS, reprises, disjoncteur, canary et métriques sans code. L'invocation de service de Dapr n'est pas utilisée, car elle ferait doublon. | Un proxy par Pod. |
| **Une base par service, vérifiée par le réseau** | Une `AuthorizationPolicy` n'accepte que le compte de service propriétaire de chaque base. La règle d'architecture est appliquée, pas seulement convenue. | Des données copiées (nom du client dans l'opportunité), mises à jour par événements ou figées à la création. |
| **HPA sur le conteneur `app`** | La mesure `ContainerResource` ignore le CPU des sidecars, qui fausserait la décision. | Demande Kubernetes 1.30 ou plus. |
| **Même code pour v1 et v2** | Le numéro de version de l'image active la prévision pondérée. Le canary démontre une vraie évolution de l'API sans dupliquer les sources. | Le comportement dépend d'une variable fixée au build. |
| **Images officielles, manifests maison** | Les StatefulSets sont lisibles et sans dépendance à un catalogue tiers. | Pas de haute disponibilité des données (voir [Limites](#limites-connues)). |

## API

Chaque service publie sa documentation OpenAPI interactive :

| Service | Swagger UI | Principales routes (`/api/v1`) |
|---|---|---|
| Clients | [/docs/customers/ui](http://localhost:8080/docs/customers/ui) | `POST GET /customers`, `GET PUT DELETE /customers/{id}` |
| Opportunités | [/docs/opportunities/ui](http://localhost:8080/docs/opportunities/ui) | `POST GET /opportunities`, `PATCH /opportunities/{id}/stage`, `GET /opportunities/{id}/history` |
| Notifications | [/docs/notifications/ui](http://localhost:8080/docs/notifications/ui) | `GET /notifications` |
| Analytics | [/docs/analytics/ui](http://localhost:8080/docs/analytics/ui) | `GET /analytics/summary`, `/pipeline`, `/owners`, `/sales`, `/activity` |

Règles du pipeline : `PROSPECTING → QUALIFICATION → PROPOSAL → NEGOTIATION → WON`. Une affaire ouverte peut avancer, reculer ou être perdue, avec un motif obligatoire. Elle ne se gagne qu'après la négociation. Une affaire close ne change plus.

Les erreurs des services Spring Boot suivent le format `application/problem+json`. L'en-tête `X-Service-Version` indique la version qui a répondu.

## Installation

### Prérequis

16 Go de RAM, dont 10 Go pour Docker, 30 Go de disque et le port 8080 libre.

| Outil | Version | Windows (winget) |
|---|---|---|
| Docker Desktop, ou Docker Engine sous Linux | récente | `Docker.DockerDesktop` |
| kind | 0.33 ou plus | `Kubernetes.kind` |
| kubectl | 1.35 à 1.37 | `Kubernetes.kubectl` |
| Helm | 3.14 ou plus | `Helm.Helm` |

Sous Linux, votre utilisateur doit appartenir au groupe `docker`. Installez kind, kubectl et Helm depuis leurs sites officiels, par exemple dans `~/.local/bin`.

Sous Windows, dans un PowerShell **administrateur**, puis redémarrage :

```powershell
wsl --install
```

```powershell
winget install Docker.DockerDesktop Kubernetes.kind Kubernetes.kubectl Helm.Helm
```

Donnez ensuite assez de mémoire à Docker. Créez `%UserProfile%\.wslconfig` avec ce contenu, puis exécutez `wsl --shutdown` et relancez Docker Desktop :

```ini
[wsl2]
memory=11GB
swap=8GB
```

### Déploiement

```powershell
.\crm.ps1 up
```

Si PowerShell refuse d'exécuter le script, autorisez les scripts locaux pour la fenêtre en cours : `Set-ExecutionPolicy -Scope Process RemoteSigned`.

La commande enchaîne les étapes suivantes. Elle peut être relancée après une interruption.

1. Création du cluster kind : un plan de contrôle et deux nœuds de travail.
2. Installation de Metrics Server, Istio, Dapr, Prometheus, Grafana, Jaeger et Kiali, dans les versions figées par [platform/versions.env](platform/versions.env).
3. Construction des images, tests unitaires compris, puis chargement dans le cluster.
4. Déploiement des bases et des courtiers, puis des composants Dapr, puis des microservices.

Le premier lancement télécharge plusieurs gigaoctets d'images.

### Organisation du dépôt

```text
├── crm.ps1, crm.sh          Pilotage de la plateforme (Windows, Linux)
├── services/
│   ├── customer-service/    Spring Boot
│   ├── opportunity-service/ Spring Boot
│   ├── notification-service/ Python
│   ├── analytics-service/   Python
│   └── web-ui/              Interface statique (nginx)
├── charts/
│   ├── crm-data/            PostgreSQL, Kafka, RabbitMQ, Redis, Mailpit
│   ├── crm-dapr/            Composants, abonnements et reprises Dapr
│   └── crm/                 Microservices, HPA, routage et politiques Istio
├── platform/                kind, namespaces, Istio, Dapr, observabilité
├── tests/load/              Test de charge k6
└── docs/                    Contrat des événements, captures d'écran
```

## Démonstration pas à pas

Ouvrez avant de commencer l'application, Grafana et Kiali (vue *Traffic Graph*, namespace `crm`).

### 1. Créer un client et une opportunité

Dans l'application, cliquez sur **Nouveau client**, puis sur **Ouvrir une opportunité**. Ou lancez le scénario complet :

```powershell
.\crm.ps1 demo
```

L'opportunité avance station par station sur la ligne, jusqu'à « Gagnée ».

### 2. Suivre la propagation des événements

- **Application** : le panneau *Derniers mouvements* affiche chaque événement reçu par `analytics-service`.
- **Mailpit** : le client a reçu un message de bienvenue, puis un remerciement. Le commercial est prévenu à chaque étape.
- **Jaeger** : choisissez le service `opportunity-service`. Une même trace relie la requête HTTP, l'appel au service clients, la publication sur Kafka et les deux consommateurs.
- **Grafana**, section *Communication événementielle* : messages publiés et reçus, délai entre l'action et l'analyse.

![Jaeger : une même trace, de la requête HTTP aux deux consommateurs](docs/images/jaeger.png)

### 3. Vérifier la sécurité du mesh

Un Pod hors du mesh n'a pas de certificat. Son appel direct est refusé :

```powershell
kubectl --context kind-crm run intrus -n loadtest --rm -i --restart=Never --image=curlimages/curl -- -sS -m 5 http://customer-service.crm/api/v1/customers
```

Résultat attendu : `Connection reset by peer`. Kiali affiche un cadenas sur chaque liaison chiffrée.

![Kiali : graphe du trafic du namespace crm](docs/images/kiali.png)

### 4. Faire monter la charge

```powershell
.\crm.ps1 load
```

Le test dure huit minutes et passe par la passerelle. Dans Grafana, section *Autoscaling*, le CPU dépasse la cible de 60 %, puis le nombre de réplicas augmente et la latence redescend. Les réplicas en trop disparaissent environ deux minutes après la fin.

![Grafana : montée puis descente des réplicas pendant le test de charge](docs/images/autoscaling.png)

Résultats mesurés le 28 décembre 2026 (Linux, 16 cœurs, 31 Go de RAM, 120 utilisateurs simultanés) :

| Mesure | Résultat | Seuil |
|---|---|---|
| Requêtes | 199 374, soit 415 par seconde | |
| Erreurs | 0 % | < 2 % |
| Latence p95 | 32 ms | < 1 500 ms |
| Réplicas `customer-service` | 1 → 5 | |
| Réplicas `opportunity-service` | 1 → 4 | |
| Réplicas `analytics-service` | 1 → 3 | |

### 5. Livrer une nouvelle version en canary

La v2 de `opportunity-service` ajoute la prévision pondérée (`forecast`) à chaque opportunité. Envoyez-lui 10 % du trafic :

```powershell
.\crm.ps1 canary 10
```

La commande mesure la répartition sur 100 requêtes. Dans l'application, des carrés noirs (v2) apparaissent parmi les ronds rouges (v1) ; dans Grafana, la section *Canary* compare trafic, latence et erreurs des deux versions.

Pour tester la v2 sans attendre le hasard, forcez-la par un en-tête :

```powershell
curl.exe -s -i -H "x-canary: true" "http://localhost:8080/api/v1/opportunities?size=1"
```

Augmentez la part, puis validez la version :

```powershell
.\crm.ps1 canary 50
```

```powershell
.\crm.ps1 promote
```

![Application pendant un canary à 50 % : carrés noirs (v2) et ronds rouges (v1)](docs/images/canary-application.png)

![Grafana : trafic, latence et erreurs par version](docs/images/canary-grafana.png)

En cas de problème, `.\crm.ps1 rollback` renvoie tout le trafic vers la version stable.

## Exploitation

| Commande | Effet |
|---|---|
| `up` | Installe toute la plateforme |
| `deploy` | Reconstruit les images et redéploie les services. Revient aux valeurs du chart : aucun canary, v1 stable |
| `status` | Pods, autoscalers et adresses |
| `demo` | Scénario métier complet |
| `load` | Test de charge |
| `canary <n>`, `promote`, `rollback` | Livraison progressive |
| `down` | Supprime le cluster **et toutes ses données** |

**Mots de passe.** Ils sont générés au premier déploiement et ne figurent jamais dans le dépôt. Grafana se consulte sans connexion, en lecture seule. Pour obtenir le mot de passe du compte `admin` (encodé en base64) :

```powershell
kubectl --context kind-crm -n observability get secret grafana-admin -o jsonpath="{.data.password}"
```

**Alertes.** [Quatre règles Prometheus](platform/observability/alerts.yaml) surveillent les erreurs, la latence, les événements bloqués et les autoscalers à leur maximum.

**Tests unitaires.** Ils s'exécutent à chaque construction d'image. Un test en échec empêche la livraison.

## Dépannage

| Symptôme | Vérification et solution |
|---|---|
| Pods en `Pending` ou `OOMKilled` | Mémoire insuffisante : `kubectl --context kind-crm describe node`, puis augmentez `memory` dans `.wslconfig`. |
| `ImagePullBackOff` ou `up` qui dépasse son délai | Connexion lente ou instable : relancez `up`, il reprend où il s'est arrêté. Si une image bloque toujours : `docker pull <image>`, puis `kind load docker-image --name crm <image>`. |
| `up` échoue sur le port 8080 | Un autre programme l'utilise. Changez `hostPort` dans [platform/kind/cluster.yaml](platform/kind/cluster.yaml) et l'adresse en tête des scripts. |
| `TARGETS` à `<unknown>` dans `get hpa` | Metrics Server démarre : attendez une minute. |
| Erreur 503 à travers la passerelle | Le service démarre encore. Consultez `kubectl --context kind-crm -n crm logs deploy/<service> -c app`. |
| Réponse `RBAC: access denied` | Une `AuthorizationPolicy` bloque l'appel. Vérifiez le compte de service et le chemin dans [access-policies.yaml](charts/crm/templates/access-policies.yaml). |
| Aucune notification | Journaux de Dapr : `kubectl --context kind-crm -n crm logs deploy/notification-service -c daprd`. Sujets Kafka : `kubectl --context kind-crm -n crm-data exec kafka-0 -c kafka -- cat /tmp/create-topics.log`. |
| `too many open files` dans `kubectl logs -f` (Linux) | La limite inotify du système est basse. `sudo sysctl fs.inotify.max_user_instances=512` la relève jusqu'au redémarrage. |
| `*.localhost` ne s'ouvre pas | Utilisez Chrome, Edge ou Firefox, qui dirigent ces noms vers votre machine. |

## Limites connues

Le projet vise un poste de travail. Avant une mise en production réelle, il faudrait :

- **Authentifier les utilisateurs** : l'API est ouverte à qui atteint la passerelle. Istio sait valider des jetons JWT d'un fournisseur OpenID Connect.
- **Activer HTTPS** sur la passerelle, avec cert-manager. Le chiffrement mTLS ne couvre que l'intérieur du mesh.
- **Répliquer les données** : PostgreSQL, Kafka, RabbitMQ et Redis ont un seul réplica, sans sauvegarde. Des opérateurs (CloudNativePG, Strimzi) ou des services managés y répondent.
- **Réduire l'échantillonnage des traces**, aujourd'hui à 100 %, et les stocker ailleurs qu'en mémoire.
- **Versionner les schémas** des services Python avec Alembic : ils sont créés au démarrage, sans migration.
