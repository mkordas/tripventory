FROM mcr.microsoft.com/devcontainers/java:1-21-bookworm

RUN usermod -l dev -d /home/dev -m vscode \
    && groupmod -n dev vscode \
    && mkdir -p /home/dev/.gradle \
    && chown -R dev:dev /home/dev

USER dev
