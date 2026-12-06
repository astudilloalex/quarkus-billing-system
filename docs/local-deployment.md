# Local OCI deployment and Quadlet

Use **only** a disposable local PostgreSQL volume and synthetic identity and
SOAP data for this recipe. The default engine is rootless Podman 5.x; no
systemd is required. Build packaging and running the stack do not publish
images or access any real SRI service.

## Pinned JVM and images

The app's `Containerfile` builds the checksummed Gradle 9.2.1 wrapper's
Quarkus 3.40.1.2 fast-jar on Eclipse Temurin Java 25.0.5.1+2 and copies the
**complete** `build/quarkus-app/` into a Java 25 JRE image. The image runs
as UID/GID 10001, in /opt/billing, with entry point
`java -Djava.awt.headless=true -jar /opt/billing/quarkus-run.jar`.
The Java runtime includes timezone support; the application JAR retains
the packaged schema/WSDL pins, Qute template and licensed fonts.

| Image | Pinned tag + digest |
| --- | --- |
| Build and fixture compiler | `docker.io/library/eclipse-temurin:25-jdk-noble@sha256:e1a6ad3d4280bd8c0e501c240b51c85534caf2322a2ae9156fc64ed263f3892f` |
| App and fixture runtime | `docker.io/library/eclipse-temurin:25-jre-noble@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd` |
| PostgreSQL 19.0 | `docker.io/library/postgres:19-bookworm@sha256:f8b826440669ad283328d2ac8326682539eddd91867904ad5abf4ec19269d241` |

Build and run on a user-owned rootless Podman installation with subordinate
UID/GID ranges and a working OCI runtime. Check `podman info` before use.

```sh
./scripts/local/containers.sh build
./scripts/local/containers.sh up
./scripts/local/containers.sh status
podman ps
podman exec billing-local-app id -u
podman exec billing-local-app java -version
```

Tests need PostgreSQL and OIDC; run `./gradlew clean build` separately. The
multi-stage image assembles the same JVM package without running integration
tests inside its build layer. Build arguments and contexts do not contain
deployment secrets. The ignore files allowlist source/build inputs only.

For an environment with a populated Java 25 Gradle cache but no DNS in
the container build network, the explicit alternate path assembles the
same package in a clean host checkout and sends only the resulting
distribution and compiled health probe to the pinned JRE image:

```sh
BILLING_CONTAINER_BUILD_MODE=prebuilt BILLING_BUILD_OFFLINE=true \
  ./scripts/local/containers.sh build
```

Do not copy a user's Gradle cache, settings file, P12, or secret into the
OCI build context. This alternative does not claim the multi-stage
network build ran.

## Environment and persistence

The script creates a private .local-billing/{prefix}/ directory (ignored by
git; files mode 0600) and generates fresh disposable passwords and a 32-byte
AES encryption key. Keep these files with the matching disposable volume.
The named volume `billing-local-pgdata` is mounted at
`/var/lib/postgresql` (PostgreSQL 19 image's PGDATA layout). No host DB port
is published. First start uses the admin only to set up the migration and
runtime roles via `scripts/setup-local-db.sh`; Flyway uses the migration
role, all reactive work the restricted runtime role.

| Local app configuration | Value / source |
| --- | --- |
| QUARKUS_PROFILE, QUARKUS_SCHEDULER_ENABLED | test, true (explicit local runner) |
| BILLING_REACTIVE_URL / BILLING_JDBC_URL | postgresql://billing-db:5432/billing_local / jdbc:postgresql://billing-db:5432/billing_local |
| BILLING_RUNTIME_USERNAME / PASSWORD | billing_runtime / generated |
| BILLING_MIGRATION_USERNAME / PASSWORD | billing_migrator / generated |
| BILLING_CERTIFICATE_KEY | generated Base64 32 bytes, retained across restarts |
| BILLING_OIDC_ISSUER / AUDIENCE | http://billing-fixtures:8181 / billing-local-api |
| BILLING_SRI_RECEPTION_TEST_URL / AUTHORIZATION_TEST_URL | http://billing-fixtures:8181/receive and /lookup |
| BILLING_SRI_RECEPTION_PRODUCTION_URL / AUTHORIZATION_PRODUCTION_URL | also local simulator; non-TEST receipts rejected, never real SRI |
| BILLING_JOB_TICK_INTERVAL / BATCH_SIZE / LEASE_DURATION / MAX_FAILURES | 1s / 10 / PT60S / 5 |
| BILLING_MANAGEMENT_HOST / PORT | 0.0.0.0 inside isolated container / 9000, published loopback only |

Business port 8080, management port 9000, fixture port 8181 are published
only on 127.0.0.1. Override host ports with BILLING_LOCAL_APP_PORT,
BILLING_LOCAL_MANAGEMENT_PORT, BILLING_LOCAL_FIXTURE_PORT. Use
BILLING_LOCAL_PREFIX and BILLING_LOCAL_STATE for separate disposable
stacks. The standalone `FixtureServer` generates an ephemeral RSA OIDC
key pair and a local SOAP receipt/lookup stub; the fixture token endpoint
is not a production authentication system. The SOAP stub retains receipts
only in its own memory; restart the app without restarting the fixture
when exercising lease recovery. Both fixture and app run non-root.

```sh
TOKEN=$(./scripts/local/containers.sh token billing-reader)
curl -fsS -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/documents
curl -fsS http://127.0.0.1:9000/q/health/live
curl -fsS http://127.0.0.1:9000/q/health/ready
./scripts/local/containers.sh restart
```

Optional [explicit email delivery](email-delivery.md) is disabled in newly
generated local stack settings. The disposable test profile always uses the
Quarkus mock mailbox. Set BILLING_LOCAL_ENABLE_MOCK_EMAIL=true only when
creating a fresh disposable stack to exercise explicit mock delivery; the
existing private app.env is never overwritten. No external mail; no external mail is part of the walkthrough. Configure real SMTP only in a separate
operator-approved deployment.

Shutdown stops new scheduler batches; unfinished claims remain in PostgreSQL
and are recovered by lease expiry/token fencing. The app never resets leases
on startup. Health command is the small JRE-only HealthProbe class.
For a controlled disposable database outage:

```sh
podman stop billing-local-db
curl -i http://127.0.0.1:9000/q/health/ready # after readiness observes lost DB: 503
curl -i http://127.0.0.1:9000/q/health/live  # 200
podman start billing-local-db
# wait for readiness 200; the database volume and document remain
```

`./scripts/local/containers.sh down` removes only the named containers
and network, retaining volume and environment. `up` recreates the same
stack. Removing the disposable volume and matching generated environment is
an explicit operation: `./scripts/local/containers.sh reset --confirm-disposable`.

## User-scoped Quadlet (existing PostgreSQL and OIDC)

The sample `deploy/quadlet/billing.container` is for an operator with
the DB, roles, identity provider and network already provisioned. It is
not the disposable token issuer. The environment example uses placeholders
and explicitly disabled SRI targets; configure actual external services
only as a separate authorized operator action.

```sh
install -d -m 700 ~/.config/containers/systemd ~/.config/quarkus-billing
install -m 600 deploy/quadlet/billing.container ~/.config/containers/systemd/billing.container
install -m 600 deploy/quadlet/billing.env.example ~/.config/quarkus-billing/billing.env
# Edit the protected environment file with the operator's actual settings.
systemctl --user daemon-reload
systemctl --user start billing.service
systemctl --user restart billing.service
journalctl --user -u billing.service -f
```

Use the local app image tag `localhost/quarkus-billing-system:0.1.0-local`.
The sample binds business and management ports to host loopback; configure
a trusted reverse proxy/management network as appropriate. Keep the
application environment file protected or provision deployment secrets
through the operator's secret facility. Health URI is /q/health/ready on
port 9000; the image's health command checks it internally. Quadlet
generator syntax can be checked with
`QUADLET_UNIT_DIRS="$PWD/deploy/quadlet" quadlet -dryrun -user`.

## Recorded local OCI evidence and Podman-specific limitation

Executor capability check: Podman 5.4.2 with its installed conmon could not
create a rootless user namespace (no subordinate ranges; writing
/proc/.../setgroups failed with read-only filesystem). Do not claim an
actual Podman container run in this executor. The generator did successfully
parse the user Quadlet and emit its ExecStart/health options.

The available **rootless Docker** daemon was used for the portable OCI
runtime check. Its normal multi-stage build could not resolve
downloads.gradle.org inside the container build network. The explicit
cache-backed alternative succeeded from clean checkout
`027b26fff1016dda709feec489ebc54897520d76` using Temurin 25.0.5.1+2,
the same wrapper and pinned JRE. Local image ID:
`sha256:3aaed6336eb607a9d27e759ac2d57c9ce603aff770fd65b231a60a2f89ff3d0e`.
The standalone fixture image was built in the pinned JDK/JRE stages.
Evidence commands used `BILLING_CONTAINER_ENGINE=docker`,
`BILLING_CONTAINER_BUILD_MODE=prebuilt`, `BILLING_BUILD_OFFLINE=true`
and separate local ports 8180/9180/8182.

Actual checks: UID 10001, Java 25.0.5.1+2, readiness 200, V1–V16 from an
empty volume, authenticated durable document read 200. App restart retained
byte-identical detail. Stopping the actual PostgreSQL container returned
readiness 503 DOWN while liveness remained 200; restoring it returned
readiness 200 UP and the same V16 migration count (16), synthetic records
and byte-identical detail. The package contains Qute/fonts/W3C/WSDL pins
and no PKCS#12/private key files. The fixture counter remained zero because
the original official fiscal archives had not yet been retrieved in that
older package, and the production XML adapter failed closed. That historical
check was a safety-gate proof, not an authorization. Current source archives
and guide are byte-pinned; the packaged full walkthrough is verified by #31.

The Podman recipe is provided and the OCI runtime acceptance was exercised
with the available rootless Docker engine. Actual Podman execution requires
a runner with functioning rootless namespaces (and build DNS or the documented
cache-backed path); do not treat the Docker evidence as a Podman run. No images
were published or live SRI requests made.
