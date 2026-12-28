# syntax=docker/dockerfile:1

# 1) Dépendances installées dans un environnement isolé, puis tests unitaires.
FROM python:3.13-slim AS build
WORKDIR /src
RUN python -m venv /venv
COPY requirements.txt .
RUN --mount=type=cache,target=/root/.cache/pip /venv/bin/pip install -r requirements.txt
COPY app ./app
COPY tests ./tests
RUN /venv/bin/python -m unittest discover -s tests -t .

# 2) Image finale : l'environnement et le code, sans les tests, utilisateur sans privilège.
FROM python:3.13-slim
WORKDIR /srv
COPY --from=build /venv /venv
COPY app ./app
ARG APP_VERSION=1.0.0
ENV APP_VERSION=${APP_VERSION} \
    PATH=/venv/bin:$PATH \
    PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1
USER 10001
EXPOSE 8080
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8080", "--no-access-log"]
