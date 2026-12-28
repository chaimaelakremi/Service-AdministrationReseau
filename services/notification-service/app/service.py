"""Cas d'usage : transformer un événement en notifications, puis les envoyer.

Deux étapes séparées par une file RabbitMQ : la lecture du flux Kafka n'attend jamais
le serveur de messagerie, et chaque envoi est repris indépendamment des autres.
"""

import logging
import os
import smtplib
import uuid
from email.message import EmailMessage

import httpx
from prometheus_client import Counter
from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert

from . import rules
from .db import Session
from .events import Event
from .models import FAILED, PENDING, SENT, Notification, ProcessedEvent, now

log = logging.getLogger(__name__)

DAPR_URL = f"http://localhost:{os.getenv('DAPR_HTTP_PORT', '3500')}"
TASKS_PUBSUB = os.getenv("TASKS_PUBSUB", "crm-tasks")
TASKS_TOPIC = os.getenv("TASKS_TOPIC", "notification-tasks")
SMTP_HOST = os.getenv("SMTP_HOST", "localhost")
SMTP_PORT = int(os.getenv("SMTP_PORT", "1025"))
SENDER = os.getenv("MAIL_FROM", "crm@crm.local")

NOTIFICATIONS = Counter("crm_notifications", "Notifications par résultat", ["status"])

_dapr = httpx.Client(base_url=DAPR_URL, timeout=5.0)


def handle_event(event: Event) -> None:
    """Enregistre les notifications d'un événement puis met leur envoi en file."""
    with Session.begin() as session:
        is_new = session.execute(
            insert(ProcessedEvent)
            .values(event_id=event.event_id, processed_at=now())
            .on_conflict_do_nothing()
            .returning(ProcessedEvent.event_id)
        ).first()
        if is_new:
            for message in rules.build_messages(event.event_type, event.payload):
                session.add(
                    Notification(
                        event_id=event.event_id,
                        kind=message.kind,
                        recipient=message.recipient,
                        subject=message.subject,
                        body=message.body,
                    )
                )

    # Relu même pour un doublon : si la mise en file avait échoué, la relivraison la termine.
    with Session() as session:
        pending = session.scalars(
            select(Notification.id).where(
                Notification.event_id == event.event_id, Notification.status == PENDING
            )
        ).all()
    for notification_id in pending:
        _dapr.post(
            f"/v1.0/publish/{TASKS_PUBSUB}/{TASKS_TOPIC}",
            json={"notificationId": str(notification_id)},
        ).raise_for_status()


def send_notification(notification_id: uuid.UUID) -> bool:
    """Envoie une notification. Renvoie False si l'envoi a échoué et doit être repris."""
    with Session.begin() as session:
        # Le verrou de ligne empêche deux travailleurs d'envoyer le même message.
        notification = session.get(Notification, notification_id, with_for_update=True)
        if notification is None or notification.status == SENT:
            return True
        notification.attempts += 1
        try:
            _send_mail(notification)
        except (OSError, smtplib.SMTPException) as error:
            notification.last_error = str(error)
            NOTIFICATIONS.labels("retry").inc()
            log.warning("Envoi de %s échoué : %s", notification_id, error)
            return False
        notification.status = SENT
        notification.sent_at = now()
        notification.last_error = None
    NOTIFICATIONS.labels("sent").inc()
    return True


def mark_failed(notification_id: uuid.UUID) -> None:
    """Appelé par la file des messages morts, une fois toutes les reprises épuisées."""
    with Session.begin() as session:
        notification = session.get(Notification, notification_id, with_for_update=True)
        if notification is None or notification.status != PENDING:
            return
        notification.status = FAILED
    NOTIFICATIONS.labels("failed").inc()


def _send_mail(notification: Notification) -> None:
    mail = EmailMessage()
    mail["From"] = SENDER
    mail["To"] = notification.recipient
    mail["Subject"] = notification.subject
    mail["Message-ID"] = f"<{notification.id}@crm.local>"
    mail.set_content(notification.body)
    with smtplib.SMTP(SMTP_HOST, SMTP_PORT, timeout=10) as smtp:
        smtp.send_message(mail)
