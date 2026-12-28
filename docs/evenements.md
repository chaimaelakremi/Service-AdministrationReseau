# Contrat des événements

## Enveloppe

Tous les événements métier partagent cette structure. Dapr la transporte dans le champ `data` d'un CloudEvent.

```json
{
  "eventId": "7f1c6f0e-0f0c-4c55-9b0e-3a3f6f0f2a11",
  "eventType": "opportunity.stage_changed",
  "aggregateId": "b3b1c1de-6f55-4b52-8f0a-0c8a3f0f9b77",
  "version": 3,
  "occurredAt": "2026-12-27T20:15:30.123456Z",
  "payload": {}
}
```

| Champ | Rôle |
|---|---|
| `eventId` | Unique. Sert à écarter les doublons. |
| `aggregateId` | Client ou opportunité concerné. Sert de clé de partition Kafka : les événements d'un même objet restent ordonnés. |
| `version` | Croît à chaque modification de l'objet. Permet d'ignorer un événement plus ancien que l'état connu. |

## Catalogue

| Sujet Kafka | Type | Émis quand | E-mail envoyé à |
|---|---|---|---|
| `customer-events` | `customer.created` | Un client est créé | Client |
| | `customer.updated` | Sa fiche change | |
| | `customer.archived` | Il est archivé | |
| `opportunity-events` | `opportunity.created` | Une opportunité est ouverte | Commercial |
| | `opportunity.updated` | Son intitulé, montant ou responsable change | |
| | `opportunity.stage_changed` | Elle change d'étape | Commercial |
| | `opportunity.won` | Elle est gagnée | Commercial et client |
| | `opportunity.lost` | Elle est perdue | Commercial |

### `payload` d'un client

`id`, `name`, `email`, `phone`, `company`, `segment`, `status`, `createdAt`, `updatedAt`, `version`

### `payload` d'une opportunité

`id`, `title`, `customerId`, `customerName`, `customerEmail`, `ownerName`, `ownerEmail`, `amount`, `stage`, `previousStage`, `expectedCloseDate`, `lostReason`, `createdAt`, `closedAt`

`previousStage` n'est renseigné que lors d'un changement d'étape.

## File de tâches

`notification-service` place une tâche par e-mail dans RabbitMQ, sujet `notification-tasks` :

```json
{ "notificationId": "0d1f2c3b-…" }
```

## Garanties

| Étape | Garantie | Mécanisme |
|---|---|---|
| Écriture en base et publication | Aucun événement perdu | Table `outbox_events`, écrite dans la même transaction puis relayée vers Dapr |
| Livraison | Au moins une fois | Kafka, puis reprises Dapr espacées (6 au maximum) |
| Analytics | Doublons et désordre sans effet | Une ligne n'est remplacée que par une `version` supérieure |
| Notifications | Un événement ne crée ses messages qu'une fois | Table `processed_events` |
| Envoi d'un e-mail | Un seul travailleur à la fois | Verrou de ligne ; un message déjà envoyé est ignoré |
| Échec définitif | Rien ne disparaît en silence | Sujet Kafka `crm-dead-letter` ; statut `FAILED` pour un e-mail |

Un doublon d'e-mail reste possible dans un seul cas : l'arrêt brutal du service entre l'envoi SMTP et la validation en base.

## Faire évoluer le contrat

Ajouter un champ est sans risque : les consommateurs ignorent ce qu'ils ne connaissent pas. Renommer ou supprimer un champ demande un nouveau type d'événement, publié en parallèle de l'ancien jusqu'à la migration des consommateurs.
