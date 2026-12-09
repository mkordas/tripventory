FROM mcr.microsoft.com/devcontainers/java:1-21-bookworm

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        postgresql-client \
        unzip \
        zip \
    && rm -rf /var/lib/apt/lists/*
