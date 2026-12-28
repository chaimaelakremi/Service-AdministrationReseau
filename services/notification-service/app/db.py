"""Connexion à la base du service et création initiale du schéma."""

import logging
import os
import time

from sqlalchemy import URL, create_engine, text
from sqlalchemy.exc import OperationalError
from sqlalchemy.orm import DeclarativeBase, sessionmaker

log = logging.getLogger(__name__)

# Verrou consultatif : un seul réplica crée le schéma, les autres attendent.
SCHEMA_LOCK = 7_310_001


class Base(DeclarativeBase):
    pass


engine = create_engine(
    URL.create(
        "postgresql+psycopg",
        username=os.getenv("DB_USER", "postgres"),
        password=os.getenv("DB_PASSWORD", ""),
        host=os.getenv("DB_HOST", "localhost"),
        port=int(os.getenv("DB_PORT", "5432")),
        database=os.getenv("DB_NAME", "postgres"),
    ),
    pool_size=5,
    max_overflow=5,
    pool_pre_ping=True,
)
Session = sessionmaker(engine, expire_on_commit=False)


def init_schema(attempts: int = 30, delay_seconds: float = 2.0) -> None:
    for attempt in range(1, attempts + 1):
        try:
            with engine.begin() as connection:
                connection.execute(text("select pg_advisory_xact_lock(:key)"), {"key": SCHEMA_LOCK})
                Base.metadata.create_all(connection)
            return
        except OperationalError:
            if attempt == attempts:
                raise
            log.info("Base indisponible, nouvel essai (%d/%d)", attempt, attempts)
            time.sleep(delay_seconds)


def is_ready() -> bool:
    try:
        with engine.connect() as connection:
            connection.execute(text("select 1"))
        return True
    except OperationalError:
        return False
