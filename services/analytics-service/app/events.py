"""Enveloppe commune des événements métier (contrat décrit dans docs/evenements.md)."""

from datetime import datetime
from typing import Any
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field


class Event(BaseModel):
    model_config = ConfigDict(extra="ignore")

    event_id: UUID = Field(alias="eventId")
    event_type: str = Field(alias="eventType")
    aggregate_id: UUID = Field(alias="aggregateId")
    version: int
    occurred_at: datetime = Field(alias="occurredAt")
    payload: dict[str, Any]


def parse_cloud_event(body: dict[str, Any]) -> Event:
    """Dapr enveloppe le message dans un CloudEvent : l'événement métier est dans `data`."""
    return Event.model_validate(body.get("data"))
