"""Métriques métier lues par Prometheus et affichées dans Grafana."""

import logging
from collections.abc import Iterator

from prometheus_client import REGISTRY, Counter, Histogram
from prometheus_client.core import GaugeMetricFamily
from prometheus_client.registry import Collector
from sqlalchemy.exc import SQLAlchemyError

from . import queries

log = logging.getLogger(__name__)

EVENTS = Counter("crm_events_processed", "Événements métier projetés", ["type"])
EVENT_LAG = Histogram(
    "crm_event_lag_seconds",
    "Délai entre l'action métier et sa prise en compte dans les analyses",
    buckets=(0.1, 0.25, 0.5, 1, 2, 5, 10, 30, 60),
)


class PipelineCollector(Collector):
    """Interroge la base au moment du scrape. Tous les réplicas voient la même base :
    dans Grafana, agréger avec max() et non sum()."""

    def describe(self) -> list:
        return []

    def collect(self) -> Iterator[GaugeMetricFamily]:
        try:
            stages, customer_count = queries.business_totals()
        except SQLAlchemyError as error:
            log.warning("Totaux métier indisponibles : %s", error)
            return
        count = GaugeMetricFamily("crm_pipeline_opportunities", "Opportunités par étape", labels=["stage"])
        value = GaugeMetricFamily("crm_pipeline_value", "Montant du pipeline par étape", labels=["stage"])
        for total in stages:
            count.add_metric([total.stage], total.count)
            value.add_metric([total.stage], total.value)
        yield count
        yield value
        yield GaugeMetricFamily("crm_active_customers", "Clients actifs", value=customer_count)


def register() -> None:
    REGISTRY.register(PipelineCollector())
