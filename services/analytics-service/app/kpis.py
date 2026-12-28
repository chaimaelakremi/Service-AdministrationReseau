"""Calcul des indicateurs commerciaux. Module sans dépendance externe : il se teste seul."""

from collections.abc import Iterable
from dataclasses import dataclass

OPEN_STAGES = ("PROSPECTING", "QUALIFICATION", "PROPOSAL", "NEGOTIATION")
ALL_STAGES = (*OPEN_STAGES, "WON", "LOST")

# Modèle de prévision du service analytics : probabilité de gain par étape ouverte.
WIN_PROBABILITY = {"PROSPECTING": 0.10, "QUALIFICATION": 0.25, "PROPOSAL": 0.50, "NEGOTIATION": 0.75}


@dataclass(frozen=True)
class StageTotal:
    stage: str
    count: int
    value: float


def complete_stages(rows: Iterable[tuple[str, int, float]]) -> list[StageTotal]:
    """Une entrée par étape, dans l'ordre du pipeline, y compris les étapes vides."""
    found = {stage: (count, float(value)) for stage, count, value in rows}
    return [StageTotal(stage, *found.get(stage, (0, 0.0))) for stage in ALL_STAGES]


def win_rate(won: int, lost: int) -> float | None:
    """Part des affaires closes qui sont gagnées ; None tant qu'aucune n'est close."""
    closed = won + lost
    return round(won / closed, 4) if closed else None


def summarize(stages: list[StageTotal], customers: int, average_cycle_days: float | None) -> dict:
    totals = {s.stage: s for s in stages}
    opened = [totals[stage] for stage in OPEN_STAGES]
    won, lost = totals["WON"], totals["LOST"]
    return {
        "customers": customers,
        "openOpportunities": sum(s.count for s in opened),
        "openValue": round(sum(s.value for s in opened), 2),
        "weightedValue": round(sum(s.value * WIN_PROBABILITY[s.stage] for s in opened), 2),
        "wonCount": won.count,
        "wonValue": round(won.value, 2),
        "lostCount": lost.count,
        "lostValue": round(lost.value, 2),
        "winRate": win_rate(won.count, lost.count),
        "averageDealSize": round(won.value / won.count, 2) if won.count else None,
        "averageCycleDays": round(average_cycle_days, 2) if average_cycle_days is not None else None,
    }
