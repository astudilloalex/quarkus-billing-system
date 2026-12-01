# Quarkus Billing System

A Java JVM application for electronic billing. The business API will use
`/api/v1`; Quarkus operational endpoints are under `/q`.

## Prerequisites

- JDK 25 (including `java`, `javac`, and `keytool`).
- Network access to the Gradle distribution and Maven/Gradle repositories for the
  first build.

The checked-in, checksummed Gradle wrapper pins Gradle **9.2.1**. The Quarkus
Gradle plugin and platform BOM both pin **3.40.1.2**. No separately installed
Gradle, database or identity provider is required for the bootstrap.

## Run locally

From the repository root:

```sh
java -version
./gradlew --version
./gradlew quarkusDev
```

The default local URL is <http://localhost:8080>. In another terminal:

```sh
curl -fsS http://localhost:8080/q/health/live
curl -fsS http://localhost:8080/q/openapi
```

Liveness returns HTTP 200 with `status: UP`. OpenAPI returns the service's
OpenAPI document. Stop dev mode with Ctrl+C.

## Build, test and run the JVM distribution

```sh
./gradlew clean build
java -jar build/quarkus-app/quarkus-run.jar
```

The fast-jar entry point is `build/quarkus-app/quarkus-run.jar`. Keep the **entire**
`build/quarkus-app/` distribution together (including its `app/`, `lib/` and
`quarkus/` directories); the runner JAR alone is not a self-contained artifact.
Use the same health and OpenAPI checks above against the packaged application.

Run `./gradlew test` for the JVM tests.

See [architecture and HTTP conventions](docs/architecture.md).
