# Local backend startup

The backend runs with JDK 21 and MySQL. Running a workflow also requires storage and the external
services for its job type.

1. Create a **new development database** and inspect [schema.sql](sql/schema.sql) before importing
   it. The file contains Quartz tables, platform tables, and seed data, and it drops existing
   tables. For an existing database, use the [release upgrade runbooks](upgrades/README.md) and
   check the current schema before applying changes. To apply the optional index changes,
   follow the execution steps in [index-tuning.sql](sql/index-tuning.sql).
2. Configure the `dev` profile for your machine in
   `flink-platform-web/src/main/resources/application-dev.yml`. Check the `master_platform` MySQL
   datasource, authentication, HTTP and gRPC ports. Configure the selected storage backend in
   `flink-platform-storage/flink-platform-storage-base/src/main/resources/storage-dev.yml`. Keep
   machine-specific credentials out of commits. See [configuration](configuration.md) for settings.
3. Select JDK 21 (`mise.toml` requests it), then compile the backend and its reactor dependencies:

   ```bash
   ./mvnw -pl flink-platform-web -am compile
   ```

   The web module copies any existing `flink-platform-ui/frontend/dist` assets into
   `flink-platform-web/src/main/resources/static`. Follow the [full build instructions](../README.md#compile)
   to build Runnelo UI too. If this checkout still contains the legacy frontend, back up its
   checkout and generated static files before initializing the new submodule, or use a fresh checkout.

4. Use the [Maven package and launch commands](../README.md#compile), or start
   `com.flink.platform.web.PlatformWebApplication` from the IDE with the `dev` profile. The
   checked-in dev settings use HTTP port `9104` and gRPC port `9898`. MySQL must be reachable.
   Verify storage and execution services before running workflows. To start MySQL and the backend
   together, use [Docker Compose's `local` profile](../README.md#run-locally-with-docker).

The [Runnelo UI](https://github.com/itinycheng/runnelo-ui) submodule has its own
[development instructions](https://github.com/itinycheng/runnelo-ui#quick-start). Its default
development mode uses mocks; running it does not verify backend integration.
For an embedded deployment with CAS or OIDC, set `auth.frontend-url` to the URL
serving the embedded UI and register it with the identity provider.
