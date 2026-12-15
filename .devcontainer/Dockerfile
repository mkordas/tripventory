FROM debian:trixie-slim

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        bzip2 \
        ca-certificates \
        curl \
        git \
        less \
        openjdk-21-jdk-headless \
        openssh-client \
        procps \
        util-linux \
        unzip \
    && rm -rf /var/lib/apt/lists/* \
    && javac_path="$(readlink -f "$(command -v javac)")" \
    && ln -s "${javac_path%/bin/javac}" /opt/java \
    && useradd --uid 1000 --user-group --create-home --shell /bin/bash dev \
    && install -d -o dev -g dev /home/dev/.gradle

ENV JAVA_HOME=/opt/java
USER dev
