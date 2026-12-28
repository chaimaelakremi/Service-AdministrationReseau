{{/* Étiquettes communes. Contexte : dict "root" $ "app" <nom> */}}
{{- define "data.labels" -}}
app: {{ .app }}
app.kubernetes.io/name: {{ .app }}
app.kubernetes.io/part-of: crm
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
{{- end }}

{{/*
Mot de passe conservé d'un déploiement à l'autre : relu dans le Secret existant, sinon généré.
Contexte : dict "root" $ "name" <secret>
*/}}
{{- define "data.password" -}}
{{- $existing := lookup "v1" "Secret" .root.Release.Namespace .name -}}
{{- if $existing -}}
{{- index $existing.data "password" | b64dec -}}
{{- else -}}
{{- randAlphaNum 32 -}}
{{- end -}}
{{- end }}

{{/*
Politique d'accès : seuls les comptes de service cités atteignent le port indiqué.
Contexte : dict "root" $ "app" <nom> "clients" <liste> "port" <port>
*/}}
{{- define "data.accessPolicy" -}}
apiVersion: security.istio.io/v1
kind: AuthorizationPolicy
metadata:
  name: {{ .app }}
  labels:
    {{- include "data.labels" . | nindent 4 }}
spec:
  selector:
    matchLabels:
      app: {{ .app }}
  action: ALLOW
  rules:
    - from:
        - source:
            principals:
              {{- range .clients }}
              - cluster.local/ns/{{ $.root.Values.clientNamespace }}/sa/{{ . }}
              {{- end }}
      to:
        - operation:
            ports: [{{ .port | quote }}]
{{- end }}
