"""Règles métier : quel événement déclenche quel message, et pour qui.

Module sans dépendance externe : il se teste seul.
"""

from dataclasses import dataclass
from typing import Any

STAGE_LABELS = {
    "PROSPECTING": "Prospection",
    "QUALIFICATION": "Qualification",
    "PROPOSAL": "Proposition",
    "NEGOTIATION": "Négociation",
    "WON": "Gagnée",
    "LOST": "Perdue",
}


@dataclass(frozen=True)
class Message:
    kind: str
    recipient: str
    subject: str
    body: str


def format_amount(amount: Any) -> str:
    """80000.5 -> '80 000,50 MAD'."""
    return f"{float(amount):,.2f}".replace(",", " ").replace(".", ",") + " MAD"


def build_messages(event_type: str, payload: dict[str, Any]) -> list[Message]:
    """Messages à envoyer pour un événement ; liste vide si l'événement n'en demande aucun."""
    builder = _BUILDERS.get(event_type)
    return builder(payload) if builder else []


def _customer_created(p: dict[str, Any]) -> list[Message]:
    return [
        Message(
            kind="customer_welcome",
            recipient=p["email"],
            subject=f"Bienvenue, {p['name']}",
            body=(
                f"Bonjour {p['name']},\n\n"
                "Votre compte client est créé. Votre interlocuteur commercial vous contactera sous peu.\n"
            ),
        )
    ]


def _opportunity_created(p: dict[str, Any]) -> list[Message]:
    return [
        Message(
            kind="opportunity_assigned",
            recipient=p["ownerEmail"],
            subject=f"Nouvelle opportunité : {p['title']}",
            body=(
                f"Bonjour {p['ownerName']},\n\n"
                f"L'opportunité « {p['title']} » ({format_amount(p['amount'])}) "
                f"pour {p['customerName']} vous est attribuée.\n"
            ),
        )
    ]


def _stage_changed(p: dict[str, Any]) -> list[Message]:
    before = STAGE_LABELS.get(p.get("previousStage") or "", "?")
    after = STAGE_LABELS.get(p["stage"], p["stage"])
    return [
        Message(
            kind="opportunity_stage_changed",
            recipient=p["ownerEmail"],
            subject=f"{p['title']} : passage en {after}",
            body=f"Bonjour {p['ownerName']},\n\n« {p['title']} » passe de {before} à {after}.\n",
        )
    ]


def _won(p: dict[str, Any]) -> list[Message]:
    return [
        Message(
            kind="opportunity_won",
            recipient=p["ownerEmail"],
            subject=f"Affaire gagnée : {p['title']}",
            body=(
                f"Bravo {p['ownerName']},\n\n"
                f"« {p['title']} » est signée pour {format_amount(p['amount'])}.\n"
            ),
        ),
        Message(
            kind="customer_thanks",
            recipient=p["customerEmail"],
            subject="Merci pour votre confiance",
            body=(
                f"Bonjour {p['customerName']},\n\n"
                f"Nous démarrons le projet « {p['title']} ». Merci de votre confiance.\n"
            ),
        ),
    ]


def _lost(p: dict[str, Any]) -> list[Message]:
    return [
        Message(
            kind="opportunity_lost",
            recipient=p["ownerEmail"],
            subject=f"Affaire perdue : {p['title']}",
            body=(
                f"Bonjour {p['ownerName']},\n\n"
                f"« {p['title']} » est classée perdue. Motif : {p.get('lostReason') or 'non précisé'}.\n"
            ),
        )
    ]


_BUILDERS = {
    "customer.created": _customer_created,
    "opportunity.created": _opportunity_created,
    "opportunity.stage_changed": _stage_changed,
    "opportunity.won": _won,
    "opportunity.lost": _lost,
}
