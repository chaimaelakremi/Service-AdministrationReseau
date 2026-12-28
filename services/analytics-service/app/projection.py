"""Projection des événements Kafka vers le modèle de lecture.

Chaque écriture est idempotente et insensible à l'ordre d'arrivée : une ligne n'est
remplacée que par une version plus récente du même agrégat.
"""

from datetime import datetime
from decimal import Decimal
from typing import Any
from uuid import UUID

from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.orm import Session as OrmSession

from .events import Event
from .models import Activity, CustomerFact, OpportunityFact


def apply(session: OrmSession, event: Event) -> None:
    p = event.payload
    if event.event_type.startswith("customer."):
        label = p["name"]
        _upsert_if_newer(
            session,
            CustomerFact,
            "customer_id",
            {
                "customer_id": event.aggregate_id,
                "name": p["name"],
                "segment": p["segment"],
                "status": p["status"],
                "version": event.version,
            },
        )
    elif event.event_type.startswith("opportunity."):
        label = p["title"]
        _upsert_if_newer(
            session,
            OpportunityFact,
            "opportunity_id",
            {
                "opportunity_id": event.aggregate_id,
                "customer_id": UUID(p["customerId"]),
                "owner_name": p["ownerName"],
                "owner_email": p["ownerEmail"],
                "amount": Decimal(str(p["amount"])),
                "stage": p["stage"],
                "created_at": datetime.fromisoformat(p["createdAt"]),
                "closed_at": datetime.fromisoformat(p["closedAt"]) if p.get("closedAt") else None,
                "version": event.version,
            },
        )
    else:
        return

    session.execute(
        insert(Activity)
        .values(
            event_id=event.event_id,
            event_type=event.event_type,
            label=label,
            occurred_at=event.occurred_at,
        )
        .on_conflict_do_nothing()
    )


def _upsert_if_newer(session: OrmSession, model: Any, key: str, values: dict[str, Any]) -> None:
    statement = insert(model).values(**values)
    session.execute(
        statement.on_conflict_do_update(
            index_elements=[key],
            set_={column: statement.excluded[column] for column in values if column != key},
            where=model.version < statement.excluded.version,
        )
    )
