#!/usr/bin/env bash
# Pilotage de la plateforme CRM (Linux, macOS, WSL). Équivalent Windows : crm.ps1.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
source platform/versions.env

CLUSTER=crm
CONTEXT="kind-$CLUSTER"
URL=http://localhost:8080
SERVICES=(customer-service opportunity-service notification-service analytics-service web-ui)
STABLE_TAG=1.0.0
CANARY_SERVICE=opportunity-service
CANARY_TAG=2.0.0

# Contexte toujours explicite : impossible d'agir par erreur sur un autre cluster.
k() { kubectl --context "$CONTEXT" "$@"; }
h() { helm --kube-context "$CONTEXT" "$@"; }
step() { printf '\n\033[1;35m==> %s\033[0m\n' "$*"; }
fail() { printf '\033[1;31mErreur : %s\033[0m\n' "$*" >&2; exit 1; }

usage() {
  cat <<'TXT'
Usage : ./crm.sh <commande>

  up           Installe tout : cluster, Istio, Dapr, observabilité, données, services
  deploy       Reconstruit les images et redéploie les services
  status       État des Pods, des autoscalers et du canary
  demo         Crée un client et une opportunité, puis suit les événements
  load         Lance la montée en charge (8 minutes)
  canary <n>   Envoie n % du trafic opportunités vers la v2, puis mesure la répartition
  promote      Fait de la v2 la version stable
  rollback     Retire la v2 et renvoie tout le trafic vers la version stable
  down         Supprime le cluster et toutes ses données
TXT
}

check() {
  step "Vérification des outils"
  for tool in docker kind kubectl helm curl; do
    command -v "$tool" >/dev/null || fail "$tool est introuvable (voir README, section Prérequis)"
  done
  docker info >/dev/null 2>&1 || fail "Docker ne répond pas : démarrez-le puis relancez"
  local gib=$(( $(docker info --format '{{.MemTotal}}') / 1024 / 1024 / 1024 ))
  if (( gib < 9 )); then
    echo "Attention : Docker dispose de ${gib} Go. 10 Go sont conseillés (voir README, section Prérequis)."
  fi
}

cluster() {
  step "Cluster Kubernetes ($CLUSTER)"
  if kind get clusters 2>/dev/null | grep -qx "$CLUSTER"; then
    echo "Déjà créé."
  else
    kind create cluster --config platform/kind/cluster.yaml --wait 180s
  fi
}

chart() { # <release> <chart> <dépôt> <version> <namespace> [options…]
  local release=$1 name=$2 repo=$3 version=$4 namespace=$5
  shift 5
  h upgrade --install "$release" "$name" --repo "$repo" --version "$version" \
    --namespace "$namespace" --wait --timeout 20m "$@"
}

platform() {
  local istio=https://blob.istio.io/istio-release/charts
  k apply -f platform/namespaces.yaml

  step "Metrics Server (requis par les autoscalers)"
  chart metrics-server metrics-server https://kubernetes-sigs.github.io/metrics-server/ \
    "$METRICS_SERVER_VERSION" kube-system -f platform/metrics-server-values.yaml

  step "Istio $ISTIO_VERSION"
  chart istio-base base "$istio" "$ISTIO_VERSION" istio-system --set defaultRevision=default
  chart istiod istiod "$istio" "$ISTIO_VERSION" istio-system -f platform/istio/istiod-values.yaml
  chart istio-ingressgateway gateway "$istio" "$ISTIO_VERSION" istio-ingress -f platform/istio/gateway-values.yaml

  step "Dapr $DAPR_VERSION"
  chart dapr dapr https://dapr.github.io/helm-charts/ "$DAPR_VERSION" dapr-system -f platform/dapr/values.yaml

  step "Prometheus, Grafana, Jaeger et Kiali"
  if ! k -n observability get secret grafana-admin >/dev/null 2>&1; then
    k -n observability create secret generic grafana-admin \
      --from-literal=username=admin \
      --from-literal=password="$(head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | cut -c1-24)"
  fi
  chart kps kube-prometheus-stack https://prometheus-community.github.io/helm-charts \
    "$KUBE_PROMETHEUS_STACK_VERSION" observability -f platform/observability/kube-prometheus-stack-values.yaml
  k apply -k platform/observability
  k -n observability rollout status deployment/jaeger --timeout=5m
  chart kiali kiali-server https://kiali.org/helm-charts "$KIALI_VERSION" istio-system \
    -f platform/observability/kiali-values.yaml
  k apply -f platform/istio/mesh.yaml
}

images() {
  step "Construction des images"
  local built=() service
  for service in "${SERVICES[@]}"; do
    # --provenance=false : sans attestation, kind sait charger l'image quel que soit le moteur Docker.
    docker build --provenance=false --build-arg APP_VERSION="$STABLE_TAG" \
      -t "crm/$service:$STABLE_TAG" "services/$service"
    built+=("crm/$service:$STABLE_TAG")
  done
  docker build --provenance=false --build-arg APP_VERSION="$CANARY_TAG" \
    -t "crm/$CANARY_SERVICE:$CANARY_TAG" "services/$CANARY_SERVICE"
  built+=("crm/$CANARY_SERVICE:$CANARY_TAG")

  step "Chargement des images dans le cluster"
  kind load docker-image --name "$CLUSTER" "${built[@]}"
}

data() {
  step "Bases PostgreSQL, Kafka, RabbitMQ, Redis"
  h upgrade --install crm-data charts/crm-data -n crm-data --wait --timeout 20m
}

services() {
  step "Composants Dapr et microservices"
  local existed=false
  h status crm -n crm >/dev/null 2>&1 && existed=true
  h upgrade --install crm-dapr charts/crm-dapr -n crm
  h upgrade --install crm charts/crm -n crm -f charts/crm/values-local.yaml --wait --timeout 20m
  if $existed; then
    # Mêmes étiquettes d'image : seul un redémarrage fait prendre en compte les nouvelles images.
    k -n crm rollout restart deployment
    k -n crm rollout status deployment --timeout=10m
  fi
}

status() {
  k get pods -n crm-data
  echo
  k get pods -n crm -L track,version
  echo
  k get hpa -n crm
  echo
  h status crm -n crm | sed -n '/^NOTES/,$p'
}

api() { # <méthode> <chemin> [json]
  local args=(-sS --fail-with-body -X "$1" "$URL/api/v1$2")
  [[ $# -gt 2 ]] && args+=(-H 'Content-Type: application/json' -d "$3")
  curl "${args[@]}" || { echo >&2; fail "$1 $2 a échoué"; }
}
field() { sed -E "s/.*\"$1\":\"([^\"]*)\".*/\1/"; }

demo() {
  local stamp customer opportunity stage
  stamp=$(date +%s)

  step "1. Création d'un client"
  customer=$(api POST /customers "{\"name\":\"Atlas Conseil $stamp\",\"email\":\"contact-$stamp@atlas.test\",\"company\":\"Atlas\",\"segment\":\"ENTERPRISE\"}")
  echo "$customer"
  # Le premier « id » de la réponse est celui du client.
  customer=$(echo "$customer" | grep -oE '"id":"[^"]+"' | head -1 | field id)

  step "2. Ouverture d'une opportunité (appel REST synchrone vers le service clients)"
  opportunity=$(api POST /opportunities "{\"title\":\"Migration cloud $stamp\",\"customerId\":\"$customer\",\"ownerName\":\"Sara Alami\",\"ownerEmail\":\"sara@crm.test\",\"amount\":80000}")
  echo "$opportunity"
  opportunity=$(echo "$opportunity" | grep -oE '"id":"[^"]+"' | head -1 | field id)

  step "3. Progression dans le pipeline jusqu'à la signature"
  for stage in QUALIFICATION PROPOSAL NEGOTIATION WON; do
    api PATCH "/opportunities/$opportunity/stage" "{\"stage\":\"$stage\"}" >/dev/null
    echo "$stage"
    sleep 1
  done

  step "4. Propagation des événements (Kafka, puis RabbitMQ)"
  local attempt mails
  for attempt in $(seq 1 30); do
    mails=$(api GET "/notifications?recipient=contact-$stamp@atlas.test")
    if [[ $(grep -o '"status":"SENT"' <<<"$mails" | wc -l) -ge 2 ]]; then
      echo "Bienvenue et remerciement envoyés au client après environ $attempt s."
      echo "Indicateurs : $(api GET /analytics/summary)"
      printf '\nApplication %s   E-mails http://mail.localhost:8080   Traces http://jaeger.localhost:8080\n' "$URL"
      return
    fi
    sleep 1
  done
  fail "Les notifications ne sont pas arrivées en 30 s (voir README, section Dépannage)"
}

load() {
  step "Montée en charge : suivez Grafana (http://grafana.localhost:8080/d/crm-overview)"
  k -n loadtest delete job k6 --ignore-not-found
  k apply -k tests/load
  k -n loadtest wait --for=condition=Ready pod -l job-name=k6 --timeout=3m
  # Interrogation régulière plutôt que « logs -f », qui échoue si la limite inotify du système est basse.
  while sleep 20; do
    date +%T
    k get hpa -n crm --no-headers
    [[ $(k -n loadtest get job k6 -o jsonpath='{.status.active}') == 1 ]] || break
  done
  k -n loadtest logs job/k6
  k -n loadtest wait --for=condition=Complete job/k6 --timeout=30s \
    || fail "Un seuil du test de charge n'est pas respecté (voir le résumé ci-dessus)"
}

set_canary() { # options --set…
  h upgrade crm charts/crm -n crm --reuse-values --wait --timeout 8m "$@" >/dev/null
}

canary() {
  local weight=${1:-}
  [[ $weight =~ ^[0-9]+$ ]] && (( weight <= 100 )) || fail "indiquez un pourcentage entre 0 et 100, par exemple : ./crm.sh canary 10"
  if ! k -n crm get deployment "$CANARY_SERVICE-canary" >/dev/null 2>&1; then
    step "Démarrage de la version $CANARY_TAG, encore sans trafic"
    set_canary --set canary.enabled=true --set canary.weight=0
  fi
  step "$weight % du trafic vers la version $CANARY_TAG"
  set_canary --set canary.enabled=true --set canary.weight="$weight"
  measure
}

measure() {
  step "Versions ayant répondu à 100 requêtes"
  sleep 3
  for _ in $(seq 1 100); do
    curl -sS -o /dev/null -D - "$URL/api/v1/opportunities?size=1" | tr -d '\r' \
      | awk 'NR==1 {code=$2} tolower($1)=="x-service-version:" {v=$2} END {print (v ? "version " v : "sans version"), "(HTTP " code ")"}'
  done | sort | uniq -c
}

promote() {
  k -n crm get deployment "$CANARY_SERVICE-canary" >/dev/null 2>&1 || fail "aucun canary en cours"
  step "Tout le trafic vers le canary, pendant que la version stable est remplacée"
  set_canary --set canary.weight=100
  set_canary --set "services.$CANARY_SERVICE.tag=$CANARY_TAG" --set "services.$CANARY_SERVICE.version=v2"
  step "Retour sur la version stable, désormais $CANARY_TAG, puis retrait du canary"
  set_canary --set canary.weight=0
  set_canary --set canary.enabled=false
  measure
}

rollback() {
  step "Tout le trafic vers la version stable, puis retrait du canary"
  set_canary --set canary.weight=0
  set_canary --set canary.enabled=false
  measure
}

down() {
  step "Suppression du cluster $CLUSTER"
  kind delete cluster --name "$CLUSTER"
}

case "${1:-}" in
  up) check; cluster; platform; images; data; services; status ;;
  deploy) check; images; data; services; status ;;
  status) status ;;
  demo) demo ;;
  load) load ;;
  canary) canary "${2:-}" ;;
  promote) promote ;;
  rollback) rollback ;;
  down) down ;;
  *) usage ;;
esac
