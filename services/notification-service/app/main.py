"""Service de notifications : consomme Kafka, met en file sur RabbitMQ, envoie les e-mails."""

import logging
import os
import uuid
from contextlib import asynccontextmanager
from typing import Any, Literal

from fastapi import Body, FastAPI, HTTPException, Query, Request, Response
from prometheus_client import CONTENT_TYPE_LATEST, generate_latest
from pydantic import ValidationError
from sqlalchemy import select

from . import service
from .db import Session, init_schema, is_ready
from .events import parse_cloud_event
from .models import Notification
from .telemetry import setup_tracing

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
log = logging.getLogger("notification-service")

VERSION = os.getenv("APP_VERSION", "dev")

# Réponses attendues par Dapr pour chaque message livré.
SUCCESS, RETRY, DROP = {"status": "SUCCESS"}, {"status": "RETRY"}, {"status": "DROP"}


@asynccontextmanager
async def lifespan(_: FastAPI):
    init_schema()
    yield


app = FastAPI(
    title="CRM · API Notifications",
    description="Historique des notifications envoyées aux clients et aux commerciaux.",
    version=VERSION,
    docs_url="/docs/notifications/ui",
    redoc_url=None,
    openapi_url="/docs/notifications/openapi",
    lifespan=lifespan,
)
setup_tracing(app, "notification-service", VERSION, os.getenv("OTLP_TRACES_ENDPOINT"))


@app.middleware("http")
async def add_version_header(request: Request, call_next):
    response = await call_next(request)
    response.headers["X-Service-Version"] = VERSION
    return response


# --- API publique -----------------------------------------------------------------------------


def to_json(n: Notification) -> dict[str, Any]:
    return {
        "id": n.id,
        "kind": n.kind,
        "recipient": n.recipient,
        "subject": n.subject,
        "body": n.body,
        "status": n.status,
        "attempts": n.attempts,
        "lastError": n.last_error,
        "createdAt": n.created_at,
        "sentAt": n.sent_at,
    }


@app.get("/api/v1/notifications", tags=["Notifications"], summary="Lister les notifications")
def list_notifications(
    status: Literal["PENDING", "SENT", "FAILED"] | None = None,
    recipient: str | None = None,
    limit: int = Query(default=20, ge=1, le=100),
) -> dict[str, Any]:
    query = select(Notification).order_by(Notification.created_at.desc()).limit(limit)
    if status:
        query = query.where(Notification.status == status)
    if recipient:
        query = query.where(Notification.recipient == recipient.strip().lower())
    with Session() as session:
        return {"items": [to_json(n) for n in session.scalars(query)]}


@app.get("/api/v1/notifications/{notification_id}", tags=["Notifications"], summary="Lire une notification")
def get_notification(notification_id: uuid.UUID) -> dict[str, Any]:
    with Session() as session:
        notification = session.get(Notification, notification_id)
    if notification is None:
        raise HTTPException(status_code=404, detail="Notification introuvable")
    return to_json(notification)


# --- Points d'entrée Dapr (jamais routés par la passerelle Istio) -------------------------------


@app.post("/events/business", include_in_schema=False)
def on_business_event(body: dict[str, Any] = Body()) -> dict[str, str]:
    try:
        event = parse_cloud_event(body)
        service.handle_event(event)
    except (ValidationError, KeyError) as error:
        # Un message mal formé ne sera jamais valide : il part en file des messages morts.
        log.error("Événement illisible : %s", error)
        return DROP
    except Exception:
        log.exception("Événement non traité, reprise demandée")
        return RETRY
    return SUCCESS


@app.post("/tasks/send", include_in_schema=False)
def on_send_task(body: dict[str, Any] = Body()) -> dict[str, str]:
    return SUCCESS if service.send_notification(task_id(body)) else RETRY


@app.post("/tasks/dead", include_in_schema=False)
def on_dead_task(body: dict[str, Any] = Body()) -> dict[str, str]:
    service.mark_failed(task_id(body))
    return SUCCESS


def task_id(body: dict[str, Any]) -> uuid.UUID:
    return uuid.UUID(body["data"]["notificationId"])


# --- Exploitation -------------------------------------------------------------------------------


@app.get("/health/live", include_in_schema=False)
def live() -> dict[str, str]:
    return {"status": "UP"}


@app.get("/health/ready", include_in_schema=False)
def ready(response: Response) -> dict[str, str]:
    if is_ready():
        return {"status": "UP"}
    response.status_code = 503
    return {"status": "DOWN"}


@app.get("/metrics", include_in_schema=False)
def metrics() -> Response:
    return Response(generate_latest(), media_type=CONTENT_TYPE_LATEST)
