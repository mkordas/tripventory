# Runtime only: PostgreSQL/PostGIS and Java, with no Gradle, Kotlin, Node, Android or iOS toolchain.
FROM postgis/postgis:18-3.7
LABEL org.opencontainers.image.source="https://github.com/mkordas/tripventory"
RUN printf 'runtime-v1\n' > /opt/tripventory-preview-runtime-version
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        ca-certificates curl git jq openjdk-21-jre-headless openssh-client procps util-linux \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --uid 1000 --user-group --create-home --shell /bin/bash dev
ENV PATH=/usr/lib/postgresql/18/bin:$PATH
# The preview script owns the loopback database, not the upstream container entrypoint.
ENTRYPOINT []
CMD ["sleep", "infinity"]
USER dev
