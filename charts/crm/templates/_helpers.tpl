{{/* Étiquettes communes. Contexte : dict "root" $ "name" <service> */}}
{{- define "crm.labels" -}}
app: {{ .name }}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/part-of: crm
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
{{- end }}

{{/*
Deployment d'un service, utilisé à l'identique pour la version stable et pour le canary.
Contexte : dict "root" $ "name" <service> "svc" <config> "track" stable|canary "tag" "version"
*/}}
{{- define "crm.deployment" -}}
{{- $values := .root.Values -}}
{{- $workload := ternary .name (printf "%s-canary" .name) (eq .track "stable") -}}
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ $workload }}
  labels:
    {{- include "crm.labels" . | nindent 4 }}
    track: {{ .track }}
    version: {{ .version }}
spec:
  {{- /* Avec un HPA, c'est lui qui décide du nombre de réplicas. */}}
  {{- if not .svc.autoscaling }}
  replicas: {{ .svc.replicas }}
  {{- end }}
  strategy:
    rollingUpdate:
      maxUnavailable: 0
      maxSurge: 1
  selector:
    matchLabels:
      app: {{ .name }}
      track: {{ .track }}
  template:
    metadata:
      labels:
        {{- include "crm.labels" . | nindent 8 }}
        track: {{ .track }}
        version: {{ .version }}
      annotations:
        checksum/config: {{ toJson .svc.env | sha256sum | quote }}
        {{- if .svc.metricsPath }}
        prometheus.io/scrape: "true"
        prometheus.io/port: "8080"
        prometheus.io/path: {{ .svc.metricsPath }}
        {{- end }}
        {{- if .svc.dapr }}
        dapr.io/enabled: "true"
        dapr.io/app-id: {{ $workload }}
        dapr.io/app-port: "8080"
        dapr.io/config: crm
        dapr.io/log-level: {{ $values.dapr.logLevel }}
        dapr.io/metrics-port: "9090"
        dapr.io/sidecar-cpu-request: {{ $values.dapr.resources.cpuRequest }}
        dapr.io/sidecar-memory-request: {{ $values.dapr.resources.memoryRequest }}
        dapr.io/sidecar-memory-limit: {{ $values.dapr.resources.memoryLimit }}
        # Prometheus est hors du mesh : il lit les métriques de Dapr sans passer par Envoy.
        traffic.sidecar.istio.io/excludeInboundPorts: "9090"
        {{- end }}
    spec:
      serviceAccountName: {{ .name }}
      enableServiceLinks: false
      terminationGracePeriodSeconds: 45
      topologySpreadConstraints:
        - maxSkew: 1
          topologyKey: kubernetes.io/hostname
          whenUnsatisfiable: ScheduleAnyway
          labelSelector:
            matchLabels:
              app: {{ .name }}
      containers:
        - name: app
          image: "{{ $values.image.registry }}/{{ .name }}:{{ .tag }}"
          imagePullPolicy: {{ $values.image.pullPolicy }}
          ports:
            - name: http
              containerPort: 8080
          envFrom:
            - configMapRef:
                name: {{ .name }}
          {{- if .svc.database }}
          env:
            - name: DB_USER
              valueFrom:
                secretKeyRef:
                  name: postgres-{{ .svc.database }}
                  key: username
            - name: DB_PASSWORD
              valueFrom:
                secretKeyRef:
                  name: postgres-{{ .svc.database }}
                  key: password
          {{- end }}
          startupProbe:
            httpGet:
              path: {{ .svc.probes.live }}
              port: http
            periodSeconds: 5
            failureThreshold: {{ div .svc.probes.startupSeconds 5 }}
          readinessProbe:
            httpGet:
              path: {{ .svc.probes.ready }}
              port: http
            periodSeconds: 5
            timeoutSeconds: 3
          livenessProbe:
            httpGet:
              path: {{ .svc.probes.live }}
              port: http
            periodSeconds: 15
            timeoutSeconds: 5
            failureThreshold: 4
          lifecycle:
            preStop:
              # Laisse à Envoy le temps de retirer ce Pod de la répartition avant l'arrêt.
              sleep:
                seconds: 5
          resources:
            {{- toYaml .svc.resources | nindent 12 }}
          securityContext:
            runAsNonRoot: true
            runAsUser: 10001
            readOnlyRootFilesystem: true
            allowPrivilegeEscalation: false
            capabilities:
              drop: [ALL]
          volumeMounts:
            - name: tmp
              mountPath: /tmp
      volumes:
        - name: tmp
          emptyDir: {}
{{- end }}

{{/*
Autoscaler horizontal. La mesure porte sur le conteneur applicatif seul : la consommation
des sidecars Envoy et Dapr ne fausse pas la décision.
Contexte : dict "root" $ "name" <service> "workload" <deployment> "min" "max" "targetCPU"
*/}}
{{- define "crm.hpa" -}}
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
metadata:
  name: {{ .workload }}
  labels:
    {{- include "crm.labels" . | nindent 4 }}
spec:
  scaleTargetRef:
    apiVersion: apps/v1
    kind: Deployment
    name: {{ .workload }}
  minReplicas: {{ .min }}
  maxReplicas: {{ .max }}
  metrics:
    - type: ContainerResource
      containerResource:
        container: app
        name: cpu
        target:
          type: Utilization
          averageUtilization: {{ .targetCPU }}
  behavior:
    scaleUp:
      stabilizationWindowSeconds: 0
      policies:
        - type: Pods
          value: 2
          periodSeconds: 30
    scaleDown:
      stabilizationWindowSeconds: 90
      policies:
        - type: Pods
          value: 1
          periodSeconds: 30
{{- end }}
