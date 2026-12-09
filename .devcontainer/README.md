# Tripventory development container

Open the repository in VS Code and run **Dev Containers: Reopen in Container**. The first start builds the JDK 21 image and downloads the Gradle wrapper and project configuration; later starts reuse the named `gradle-cache` volume.

The existing Compose PostGIS service starts alongside the development container and is available as `postgres:5432` from the container. VS Code forwards ports `8080`, `8081` and `5432` to the host.

The container supports the JVM backend and shared Kotlin/Compose development. Android emulator workflows and iOS builds still need their platform toolchains on the host.
