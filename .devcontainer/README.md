# Tripventory development container

For on-demand PR testing, use the [Preview Lite workflow](../README.md#on-demand-pr-preview-lite). Its dedicated `.devcontainer/preview` image is runtime-only and contains PostGIS and Java, with no build toolchain. The existing Compose development stack below is unchanged; select the full development configuration for it.

The slim Debian image includes a Java 21 JDK, Git, SSH, curl and unzip.

From the repository root, build the image and start the development and PostGIS services:

```sh
docker compose -f compose.yaml -f .devcontainer/compose.yaml -f .devcontainer/compose.cli.yaml up --build -d
```

The checkout is mounted at `/workspaces/tripventory`, Gradle downloads are kept in the named `gradle-cache` volume, and ports 8080 (web), 8081 (API) and 5432 (PostGIS) are available on the host.

Open a shell in the development container:

```sh
docker compose -f compose.yaml -f .devcontainer/compose.yaml -f .devcontainer/compose.cli.yaml exec dev bash
```

Run Gradle tasks from that shell or directly with `docker compose exec`. For example:

```sh
./gradlew --no-daemon help
```

The container supports the JVM backend and shared Kotlin/Compose development. Android emulator workflows and iOS builds still need their platform toolchains on the host.

Stop the services with:

```sh
docker compose -f compose.yaml -f .devcontainer/compose.yaml -f .devcontainer/compose.cli.yaml down
```
