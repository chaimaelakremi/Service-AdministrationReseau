# Passation : état du projet et procédure de vérification

Le projet a été compilé, déployé et testé le 28 décembre 2026 sous Linux (Kali, 16 cœurs, 31 Go de RAM) avec Docker 28.5, kind 0.33.0, kubectl 1.36.8 et Helm 3.22.2. Les étapes ci-dessous restent la procédure à suivre pour tout revérifier, sur cette machine ou une autre.

## Résultats obtenus

| Partie | Résultat |
|---|---|
| Images et tests unitaires | 5 images construites, 18 tests sur 18 réussis (Java 7, Python 11) |
| Charts Helm | Acceptés par `helm lint`, `helm template` et le cluster |
| Scénario métier | Affaire gagnée, 2 e-mails au client et 5 au commercial, une trace unique jusqu'aux consommateurs |
| Sécurité du mesh | Appels d'un Pod intrus refusés, bases isolées entre services, chemins internes masqués |
| Charge | Deux passages : 199 374 puis 200 074 requêtes, 0 erreur, p95 de 32 ms ; réplicas de 1 à 5, puis retour à 1 |
| Tableau de bord Grafana | Toutes les requêtes PromQL renvoient des données |
| Canary | 95 réponses v2 sur 1 000 à 10 %, 47 sur 100 à 50 % ; `rollback` et `promote` sans aucune requête en échec |
| `crm.ps1` | Corrigé en même temps que `crm.sh`, mais **jamais exécuté** : aucun Windows disponible |

## Problèmes trouvés et corrigés

| Symptôme | Cause | Correctif |
|---|---|---|
| Installation d'Istio impossible | L'ancien dépôt de charts d'Istio est vide | Nouvelle adresse officielle `blob.istio.io` dans `crm.sh` et `crm.ps1` |
| 404 sur `http://localhost:8080` | Istio complète `localhost`, sans point, en nom de service interne | `hosts: ["*"]` dans [values.yaml](charts/crm/values.yaml) |
| E-mails bloqués quand internet est instable | Mailpit cherchait le nom DNS de chaque client avant de répondre | `--smtp-disable-rdns` dans [mailpit.yaml](charts/crm-data/templates/mailpit.yaml) |
| `crm.sh load` s'arrête : `too many open files` | `kubectl logs -f` dépend de la limite inotify du système | Interrogation régulière de l'état du test |
| Kiali ne redémarre pas sans réseau | Le chart impose `imagePullPolicy: Always` | `IfNotPresent` dans [kiali-values.yaml](platform/observability/kiali-values.yaml) |
| Panneau « Erreurs 5xx par version » vide | Aucune série quand il n'y a pas d'erreur | La requête renvoie zéro |
| `up` dépasse son délai sur une connexion lente | Limite de 10 minutes par composant | 20 minutes |

## Règles à respecter

- **Demandez l'accord de l'utilisateur avant d'installer un outil.**
- Tout est rédigé en français : code, commentaires, documentation.
- Corrigez la cause dans les fichiers du dépôt, jamais seulement dans le cluster avec `kubectl edit`.
- À ne pas défaire sans raison solide :
  - `enableServiceLinks: false` sur Kafka. Sans lui, Kubernetes injecte `KAFKA_PORT` et le broker refuse de démarrer.
  - `crm-dapr` installé avant `crm`. Un sidecar Dapr lit sa configuration au démarrage.
  - Ports nommés `tcp-*` pour les bases et courtiers. Istio devinerait mal leur protocole.
  - Étiquette `track` (stable ou canary) dans les sélecteurs. `version` n'y figure pas, pour permettre la promotion.
  - `traffic.sidecar.istio.io/excludeInboundPorts`. Prometheus est hors du mesh et lit ces ports en clair.
  - `extract` et `literal_column` dans [queries.py](services/analytics-service/app/queries.py). PostgreSQL rejette les variantes naïves.

## Étape 0 : préparer la machine

Il faut 16 Go de RAM, dont 10 pour Docker, 30 Go de disque et le port 8080 libre. L'installation est décrite dans le [README](README.md#prérequis). Sous Windows, WSL demande les droits administrateur et un redémarrage : c'est à l'utilisateur de le faire.

```powershell
docker info --format "{{.MemTotal}}"; kind version; kubectl version --client; helm version
```

**Attendu** : au moins 10000000000 octets, kind 0.33 ou plus. Notez si Helm est en version 3 ou 4 (voir [Pannes probables](#pannes-probables)).

## Étape 1 : construire les images

C'est l'étape la plus susceptible d'échouer, et elle ne demande pas de cluster. Les tests unitaires s'exécutent pendant la construction. Depuis la racine du dépôt :

```powershell
docker build --provenance=false -t crm/notification-service:1.0.0 services/notification-service
```

```powershell
docker build --provenance=false -t crm/analytics-service:1.0.0 services/analytics-service
```

```powershell
docker build --provenance=false -t crm/web-ui:1.0.0 services/web-ui
```

```powershell
docker build --provenance=false -t crm/customer-service:1.0.0 services/customer-service
```

```powershell
docker build --provenance=false -t crm/opportunity-service:1.0.0 services/opportunity-service
```

**Attendu** : cinq images. `customer-service` exécute 3 tests, `opportunity-service` 4, `notification-service` 7, `analytics-service` 4.

Vérifiez ensuite que les services Python s'importent avec leurs dépendances :

```powershell
docker run --rm crm/notification-service:1.0.0 python -c "import app.main"
```

```powershell
docker run --rm crm/analytics-service:1.0.0 python -c "import app.main"
```

**Attendu** : aucune sortie.

## Étape 2 : valider les charts

```powershell
helm lint charts/crm-data charts/crm-dapr charts/crm
```

```powershell
helm template crm charts/crm -n crm -f charts/crm/values-local.yaml --set canary.enabled=true --set canary.weight=10
```

**Attendu** : aucune erreur ; dans la route `opportunity-service` du `VirtualService` `crm`, des poids de 90 et 10.

## Étape 3 : déployer

```powershell
.\crm.ps1 up
```

Lancez-la en arrière-plan : le premier passage est long. Elle s'arrête à la première erreur et peut être relancée telle quelle.

**Attendu** :

- `crm-data` : 7 StatefulSets (`postgres-*` × 4, `kafka`, `rabbitmq`, `redis`) et `mailpit`, prêts en `2/2` ;
- `crm` : quatre services en `3/3` (application, Envoy, Dapr) et `web-ui` en `2/2` ;
- quatre HPA avec un pourcentage, pas `<unknown>`, après une minute.

Contrôlez les sujets Kafka et les composants Dapr :

```powershell
kubectl --context kind-crm -n crm-data exec kafka-0 -c kafka -- cat /tmp/create-topics.log
```

```powershell
kubectl --context kind-crm -n crm logs deploy/notification-service -c daprd --tail=80
```

**Attendu** : trois sujets créés ; dans les journaux Dapr, `crm-events` et `crm-tasks` chargés, et quatre abonnements.

## Étape 4 : scénario métier

```powershell
.\crm.ps1 demo
```

**Attendu** : client et opportunité créés, étape `WON`, puis en moins de 30 secondes deux notifications `SENT` et des indicateurs où `wonCount` vaut au moins 1.

Vérifiez aussi :

- <http://crm.localhost:8080> : l'opportunité est dans la station *Gagnée* et les événements s'affichent ;
- <http://mail.localhost:8080> : deux e-mails pour le client, cinq pour le commercial ;
- <http://jaeger.localhost:8080>, service `opportunity-service` : une trace d'un `PATCH …/stage` contient aussi `analytics-service` et `notification-service` ;
- les quatre pages Swagger listées dans le [README](README.md#api).

## Étape 5 : sécurité du mesh

Les deux appels doivent **échouer** (`Connection reset by peer` ou équivalent) :

```powershell
kubectl --context kind-crm run intrus -n loadtest --rm -i --restart=Never --image=curlimages/curl -- -sS -m 5 http://customer-service.crm/api/v1/customers
```

```powershell
kubectl --context kind-crm run intrus -n loadtest --rm -i --restart=Never --image=postgres:17-alpine -- pg_isready -t 5 -h postgres-customers.crm-data
```

Les chemins internes doivent être inaccessibles par la passerelle. `/events/business` doit renvoyer la page de `web-ui` (ou une erreur 405 en `POST`), jamais une réponse d'un service :

```powershell
curl.exe -s -o NUL -w "%{http_code}" -X POST http://localhost:8080/events/business
```

## Étape 6 : charge et autoscaling

```powershell
.\crm.ps1 load
```

**Attendu** : `customer-service` et `opportunity-service` passent d'un à plusieurs réplicas pendant les quatre premières minutes ; k6 termine avec moins de 2 % d'erreurs et un p95 inférieur à 1,5 s.

- Aucun scaling : augmentez `PEAK_VUS` (120 par défaut) dans [load.js](tests/load/load.js).
- Seuils dépassés parce que le PC sature : baissez `PEAK_VUS`. Ne relevez pas les seuils.

Pendant le test, ouvrez <http://grafana.localhost:8080/d/crm-overview> et **contrôlez chaque panneau**. Pour un panneau vide, cherchez le vrai nom de la métrique dans <http://prometheus.localhost:8080>, puis corrigez [crm-overview.json](platform/observability/dashboards/crm-overview.json). À confirmer en priorité :

| Panneau | Métrique supposée |
|---|---|
| Messages publiés et reçus | `dapr_component_pubsub_egress_count`, `dapr_component_pubsub_ingress_count` |
| File de tâches RabbitMQ | `rabbitmq_queue_messages_ready` avec l'étiquette `queue` |
| Trafic, latence, canary | `istio_requests_total` avec `destination_version` |
| Événements en attente | `crm_outbox_pending` avec l'étiquette `service` |

## Étape 7 : canary

```powershell
.\crm.ps1 canary 10
```

**Attendu** : environ 10 réponses sur 100 en `version 2.0.0`, aucune erreur. Cette requête force la v2 et doit contenir `forecast` si une opportunité existe :

```powershell
curl.exe -s -i -H "x-canary: true" "http://localhost:8080/api/v1/opportunities?size=1"
```

```powershell
.\crm.ps1 rollback
```

**Attendu** : 100 réponses en `1.0.0`. Recommencez avec `canary 50`, puis :

```powershell
.\crm.ps1 promote
```

**Attendu** : 100 réponses en `2.0.0` et plus aucun Pod `opportunity-service-canary`. Pour revenir à l'état initial de la démo : `.\crm.ps1 deploy`.

## Pannes probables

Hypothèses écrites avant le premier déploiement, conservées comme aide au diagnostic. Les pannes réellement rencontrées figurent dans [Problèmes trouvés et corrigés](#problèmes-trouvés-et-corrigés).

| Symptôme | Cause probable et correctif |
|---|---|
| Erreur de compilation Java | Code écrit sans compilateur. Corrigez le fichier signalé par Maven. Les classes `outbox`, `VersionHeaderFilter` et `ApiExceptionHandler` existent dans les deux services : corrigez-les dans les deux. |
| `pip install` ne trouve pas une version | Ajustez [requirements.txt](services/analytics-service/requirements.txt) dans les deux services Python. Les paquets OpenTelemetry vont ensemble : SDK `1.x` avec instrumentation `0.y` de la même date. |
| `Schema-validation` au démarrage d'un service Java | Écart entre une entité JPA et `V1__init.sql`. Tant que rien n'est en production, modifiez `V1__init.sql` puis supprimez le PVC de la base. |
| Un chart est introuvable | Version absente. `helm search repo` après `helm repo add`, ou ajustez [versions.env](platform/versions.env). Istio 1.31 demande Kiali 2.31 ou plus. |
| Helm 4 : conflit de champ sur les webhooks d'Istio en relançant `up` | Istiod modifie ses propres webhooks. Utilisez Helm 3, ou ajoutez `--force-conflicts` aux commandes `istio-base` et `istiod` (option absente de Helm 3). |
| `daprd` redémarre : configuration ou secret introuvable | `crm-dapr` absent, ou droits manquants. Voir le `Role` à la fin de [dapr.yaml](charts/crm-dapr/templates/dapr.yaml), puis `kubectl -n crm rollout restart deployment`. |
| `daprd` ne joint pas `dapr-sentry` ou `dapr-api` | Dapr démarre avant Envoy. Vérifiez que `istio-proxy` est le premier conteneur, ou un conteneur d'initialisation. |
| `kafka-0` en `CrashLoopBackOff` | Lisez `kubectl -n crm-data logs kafka-0 -c kafka`. Suspects : écouteurs `localhost` et variables `KAFKA_*` dans [kafka.yaml](charts/crm-data/templates/kafka.yaml). |
| `rabbitmq-0` jamais prêt | Sondes trop courtes sur une machine lente : augmentez `timeoutSeconds` dans [rabbitmq.yaml](charts/crm-data/templates/rabbitmq.yaml). |
| `RBAC: access denied` | `AuthorizationPolicy` trop stricte. Voir [access-policies.yaml](charts/crm/templates/access-policies.yaml), ou `data.accessPolicy` pour les bases. |
| 404 de la passerelle sur `localhost:8080` | Observée et corrigée : voir `hosts` dans [values.yaml](charts/crm/values.yaml). |
| Notifications en `PENDING` | La file RabbitMQ n'est pas consommée. Voir les journaux `daprd` de `notification-service` et l'abonnement `notification-tasks`. |
| Quelques 503 pendant `canary` | Propagation d'Istio entre `DestinationRule` et `VirtualService`. Séparez la création du sous-ensemble et celle de la route en deux `helm upgrade`. |
| Cibles Prometheus `mesh-pods` vides | Le port `http-envoy-prom` a changé de nom. Voir `additionalScrapeConfigs` dans [les valeurs](platform/observability/kube-prometheus-stack-values.yaml). |
| Swagger UI Spring en 404 | Redirection hors de `/docs/<domaine>/`. Ajustez `springdoc.swagger-ui.path` dans `application.yml`. |

## Reste à faire

- [x] Étapes 1 à 7 conformes à l'attendu
- [x] Tous les panneaux Grafana affichent des données pendant la charge
- [x] `./crm.sh up`, `demo`, `load`, `canary`, `promote`, `rollback` et `down` exécutés sous Linux
- [x] Captures et résultats de k6 dans le README
- [ ] `down` puis `up` d'une traite, sans intervention : la reconstruction a abouti, mais plusieurs images ont dû être chargées à la main pendant une panne du réseau. À refaire avec une connexion stable
- [ ] `crm.ps1` à exécuter sous Windows
- [ ] Dépôt Git dédié au projet, à proposer à l'utilisateur
