"""Lectures du modèle analytique, avec un cache court dans Redis (state store Dapr)."""

import logging
import os
from datetime import UTC, datetime
from typing import Any

import httpx
from sqlalchemy import case, extract, func, literal_column, select

from .db import Session
from .kpis import StageTotal, complete_stages, summarize, win_rate
from .models import Activity, CustomerFact, OpportunityFact

log = logging.getLogger(__name__)

STATE_URL = (
    f"http://localhost:{os.getenv('DAPR_HTTP_PORT', '3500')}"
    f"/v1.0/state/{os.getenv('DAPR_STATE_STORE', 'crm-state')}"
)
SUMMARY_TTL_SECONDS = 2

_dapr = httpx.Client(timeout=2.0)


def summary() -> dict[str, Any]:
    cached = _read_cache("summary")
    if cached is not None:
        return cached
    with Session() as session:
        cycle_seconds = session.scalar(
            select(
                func.avg(extract("epoch", OpportunityFact.closed_at - OpportunityFact.created_at))
            ).where(OpportunityFact.stage == "WON")
        )
        result = summarize(
            _stage_totals(session),
            _active_customers(session),
            float(cycle_seconds) / 86_400 if cycle_seconds is not None else None,
        )
    result["asOf"] = datetime.now(UTC).isoformat()
    _write_cache("summary", result)
    return result


def pipeline() -> list[dict[str, Any]]:
    with Session() as session:
        return [{"stage": s.stage, "count": s.count, "value": s.value} for s in _stage_totals(session)]


def owners() -> list[dict[str, Any]]:
    """Classement des commerciaux par chiffre d'affaires gagné."""
    fact = OpportunityFact

    def count_of(condition) -> Any:
        return func.coalesce(func.sum(case((condition, 1), else_=0)), 0)

    def value_of(condition) -> Any:
        return func.coalesce(func.sum(case((condition, fact.amount), else_=0)), 0)

    is_won, is_lost = fact.stage == "WON", fact.stage == "LOST"
    is_open = fact.stage.not_in(["WON", "LOST"])
    won_value = value_of(is_won).label("won_value")
    query = (
        select(
            fact.owner_email,
            func.max(fact.owner_name),
            count_of(is_won),
            count_of(is_lost),
            won_value,
            value_of(is_open),
        )
        .group_by(fact.owner_email)
        .order_by(won_value.desc())
        .limit(20)
    )
    with Session() as session:
        return [
            {
                "ownerEmail": email,
                "ownerName": name,
                "wonCount": won,
                "lostCount": lost,
                "wonValue": float(won_amount),
                "openValue": float(open_amount),
                "winRate": win_rate(won, lost),
            }
            for email, name, won, lost, won_amount, open_amount in session.execute(query)
        ]


def monthly_sales() -> list[dict[str, Any]]:
    """Affaires gagnées par mois de clôture, sur les douze derniers mois connus."""
    # Format en littéral : passé en paramètre, PostgreSQL ne reconnaîtrait pas l'expression du GROUP BY.
    month = func.to_char(OpportunityFact.closed_at, literal_column("'YYYY-MM'")).label("month")
    query = (
        select(month, func.count(), func.sum(OpportunityFact.amount))
        .where(OpportunityFact.stage == "WON")
        .group_by(month)
        .order_by(month.desc())
        .limit(12)
    )
    with Session() as session:
        rows = session.execute(query).all()
    return [{"month": m, "wonCount": count, "wonValue": float(value)} for m, count, value in reversed(rows)]


def activity(limit: int) -> list[dict[str, Any]]:
    query = select(Activity).order_by(Activity.occurred_at.desc()).limit(limit)
    with Session() as session:
        return [
            {"eventId": a.event_id, "type": a.event_type, "label": a.label, "occurredAt": a.occurred_at}
            for a in session.scalars(query)
        ]


def business_totals() -> tuple[list[StageTotal], int]:
    """Totaux exposés à Prometheus."""
    with Session() as session:
        return _stage_totals(session), _active_customers(session)


def _stage_totals(session) -> list[StageTotal]:
    rows = session.execute(
        select(OpportunityFact.stage, func.count(), func.sum(OpportunityFact.amount)).group_by(
            OpportunityFact.stage
        )
    )
    return complete_stages((stage, count, value) for stage, count, value in rows)


def _active_customers(session) -> int:
    return session.scalar(
        select(func.count()).select_from(CustomerFact).where(CustomerFact.status == "ACTIVE")
    )


def _read_cache(key: str) -> Any | None:
    try:
        response = _dapr.get(f"{STATE_URL}/{key}").raise_for_status()
        return response.json() if response.status_code == 200 and response.content else None
    except httpx.HTTPError as error:
        log.warning("Cache indisponible en lecture : %s", error)
        return None


def _write_cache(key: str, value: Any) -> None:
    try:
        _dapr.post(
            STATE_URL,
            json=[{"key": key, "value": value, "metadata": {"ttlInSeconds": str(SUMMARY_TTL_SECONDS)}}],
        ).raise_for_status()
    except httpx.HTTPError as error:
        log.warning("Cache indisponible en écriture : %s", error)
