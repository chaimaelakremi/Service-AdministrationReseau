"""Service analytics : projette les événements métier et sert les indicateurs en temps réel."""

import logging
import os
from contextlib import asynccontextmanager
from datetime import UTC, datetime
from typing import Any

from fastapi import Body, FastAPI, Query, Request, Response
from prometheus_client import CONTENT_TYPE_LATEST, generate_latest
from pydantic import ValidationError

from . import metrics, projection, queries
from .db import Session, init_schema, is_ready
from .events import parse_cloud_event
from .telemetry import setup_tracing

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
log = logging.getLogger("analytics-service")

VERSION = os.getenv("APP_VERSION", "dev")

# Réponses attendues par Dapr pour chaque message livré.
SUCCESS, RETRY, DROP = {"status": "SUCCESS"}, {"status": "RETRY"}, {"status": "DROP"}


@asynccontextmanager
async def lifespan(_: FastAPI):
    init_schema()
    metrics.register()
    yield


app = FastAPI(
    title="CRM · API Analytics",
    description="Indicateurs commerciaux calculés à partir du flux d'événements.",
    version=VERSION,
    docs_url="/docs/analytics/ui",
    redoc_url=None,
    openapi_url="/docs/analytics/openapi",
    lifespan=lifespan,
)
setup_tracing(app, "analytics-service", VERSION, os.getenv("OTLP_TRACES_ENDPOINT"))


@app.middleware("http")
async def add_version_header(request: Request, call_next):
    response = await call_next(request)
    response.headers["X-Service-Version"] = VERSION
    return response


# --- API publique -----------------------------------------------------------------------------


@app.get("/api/v1/analytics/summary", tags=["Analytics"], summary="Indicateurs clés")
def get_summary() -> dict[str, Any]:
    return queries.summary()


@app.get("/api/v1/analytics/pipeline", tags=["Analytics"], summary="Pipeline par étape")
def get_pipeline() -> list[dict[str, Any]]:
    return queries.pipeline()


@app.get("/api/v1/analytics/owners", tags=["Analytics"], summary="Performance par commercial")
def get_owners() -> list[dict[str, Any]]:
    return queries.owners()


@app.get("/api/v1/analytics/sales", tags=["Analytics"], summary="Ventes gagnées par mois")
def get_sales() -> list[dict[str, Any]]:
    return queries.monthly_sales()


@app.get("/api/v1/analytics/activity", tags=["Analytics"], summary="Derniers événements reçus")
def get_activity(limit: int = Query(default=15, ge=1, le=100)) -> list[dict[str, Any]]:
    return queries.activity(limit)


# --- Point d'entrée Dapr (jamais routé par la passerelle Istio) ---------------------------------


@app.post("/events/business", include_in_schema=False)
def on_business_event(body: dict[str, Any] = Body()) -> dict[str, str]:
    try:
        event = parse_cloud_event(body)
        with Session.begin() as session:
            projection.apply(session, event)
    except (ValidationError, KeyError, ValueError) as error:
        # Un message mal formé ne sera jamais valide : il part en file des messages morts.
        log.error("Événement illisible : %s", error)
        return DROP
    except Exception:
        log.exception("Événement non traité, reprise demandée")
        return RETRY
    metrics.EVENTS.labels(event.event_type).inc()
    metrics.EVENT_LAG.observe(max((datetime.now(UTC) - event.occurred_at).total_seconds(), 0))
    return SUCCESS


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
def get_metrics() -> Response:
    return Response(generate_latest(), media_type=CONTENT_TYPE_LATEST)
