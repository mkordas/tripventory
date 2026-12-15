# Runtime only: PostgreSQL/PostGIS and Java, with no Gradle, Kotlin, Node, Android or iOS toolchain.
FROM postgis/postgis:18-3.7
LABEL org.opencontainers.image.source="https://github.com/mkordas/tripventory"
RUN printf 'runtime-v2\n' > /opt/tripventory-preview-runtime-version
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        ca-certificates curl git jq openjdk-21-jre-headless openssh-client openssh-server procps sudo util-linux \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --uid 1000 --user-group --create-home --shell /bin/bash dev \
    && printf 'dev ALL=(ALL) NOPASSWD:ALL\n' > /etc/sudoers.d/90-tripventory-dev \
    && chmod 0440 /etc/sudoers.d/90-tripventory-dev \
    && visudo -cf /etc/sudoers.d/90-tripventory-dev \
    && install -d -m 0755 /etc/ssh/sshd_config.d \
    && printf 'Port 2222\nPasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin no\nPubkeyAuthentication yes\n' > /etc/ssh/sshd_config.d/10-tripventory-preview.conf \
    && sed -i 's/session[[:space:]]*required[[:space:]]*pam_loginuid\.so/session optional pam_loginuid.so/g' /etc/pam.d/sshd \
    && rm -f /etc/ssh/ssh_host_*
COPY .devcontainer/preview/start-ssh.sh /usr/local/sbin/tripventory-preview-start-ssh
RUN chmod 0755 /usr/local/sbin/tripventory-preview-start-ssh
ENV PATH=/usr/lib/postgresql/18/bin:$PATH
# The preview script owns the loopback database, not the upstream container entrypoint.
ENTRYPOINT []
CMD ["sleep", "infinity"]
USER dev
