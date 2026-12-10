FROM mcr.microsoft.com/devcontainers/java:1-21-bookworm

RUN old_user="$(getent passwd 1000 | cut -d: -f1)" \
    && old_gid="$(getent passwd 1000 | cut -d: -f4)" \
    && old_group="$(getent group "$old_gid" | cut -d: -f1)" \
    && test -n "$old_user" \
    && test -n "$old_group" \
    && usermod -l dev -d /home/dev -m "$old_user" \
    && groupmod -n dev "$old_group" \
    && mkdir -p /home/dev/.gradle \
    && chown -R dev:dev /home/dev

USER dev
