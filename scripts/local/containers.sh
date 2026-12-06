#!/usr/bin/env bash
# Isolated disposable fixture stack. Never use this identity provider or DB for real data.
set -euo pipefail
umask 077
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$root"
engine="${BILLING_CONTAINER_ENGINE:-podman}"
[[ "$engine" == podman || "$engine" == docker ]] || { echo "Use podman (default) or docker." >&2; exit 2; }
prefix="${BILLING_LOCAL_PREFIX:-billing-local}"
[[ "$prefix" =~ ^[a-z][a-z0-9-]{0,40}$ ]] || { echo "Invalid local prefix." >&2; exit 2; }
state="${BILLING_LOCAL_STATE:-$root/.local-billing/$prefix}"
app_port="${BILLING_LOCAL_APP_PORT:-8080}"
management_port="${BILLING_LOCAL_MANAGEMENT_PORT:-9000}"
fixture_port="${BILLING_LOCAL_FIXTURE_PORT:-8181}"
for port in "$app_port" "$management_port" "$fixture_port"; do
  [[ "$port" =~ ^[0-9]{1,5}$ ]] && (( 10#$port >= 1024 && 10#$port <= 65535 )) || { echo "Invalid local port." >&2; exit 2; }
done
app="$prefix-app"; db="$prefix-db"; fixtures="$prefix-fixtures"
network="$prefix-net"; volume="$prefix-pgdata"
app_image="localhost/quarkus-billing-system:0.1.0-local"
fixture_image="localhost/quarkus-billing-fixtures:0.1.0-local"
pg_image="docker.io/library/postgres:19-bookworm@sha256:f8b826440669ad283328d2ac8326682539eddd91867904ad5abf4ec19269d241"

require_rootless() {
  if [[ "$engine" == podman ]]; then
    [[ "$("$engine" info --format '{{.Host.Security.Rootless}}')" == true ]] || { echo "This recipe requires rootless Podman." >&2; exit 1; }
  else
    "$engine" info --format '{{json .SecurityOptions}}' | grep -q rootless || { echo "Use a rootless Docker daemon for this alternative." >&2; exit 1; }
  fi
}
build() {
  case "${BILLING_CONTAINER_BUILD_MODE:-multi-stage}" in
    multi-stage) "$engine" build -f Containerfile -t "$app_image" . ;;
    prebuilt)
      # For an executor with an already populated Gradle cache but no
      # container build-network DNS. Transfer only the assembled package,
      # never the host Gradle cache, settings, or generated secrets.
      local context; context="$(mktemp -d)"
      (
        trap 'rm -rf -- "$context"' EXIT
        local flags=()
        [[ "${BILLING_BUILD_OFFLINE:-false}" != true ]] || flags+=(--offline)
        ./gradlew --no-daemon clean assemble --console=plain "${flags[@]}"
        cp -a build/quarkus-app "$context/quarkus-app"
        mkdir -p "$context/probe"
        javac --release 25 -d "$context/probe" scripts/local/HealthProbe.java
        "$engine" build -f scripts/local/RuntimeContainerfile -t "$app_image" "$context"
      ) ;;
    *) echo "Unknown container build mode." >&2; exit 2 ;;
  esac
  "$engine" build -f scripts/local/FixtureContainerfile -t "$fixture_image" .
}
write_env() {
  mkdir -p "$state"
  if [[ -f "$state/db.env" && -f "$state/app.env" ]]; then return; fi
  if [[ -f "$state/db.env" || -f "$state/app.env" ]]; then
    echo "Incomplete local state; restore its matching environment files or explicitly reset the disposable stack." >&2; exit 1
  fi
  if "$engine" volume inspect "$volume" >/dev/null 2>&1; then
    echo "Existing database volume without its environment files; restore the files or explicitly reset." >&2; exit 1
  fi
  local pg_password migration runtime encryption mock_email
  mock_email="${BILLING_LOCAL_ENABLE_MOCK_EMAIL:-false}"
  [[ "$mock_email" == true || "$mock_email" == false ]] || { echo "BILLING_LOCAL_ENABLE_MOCK_EMAIL must be true or false." >&2; exit 2; }
  pg_password="$(openssl rand -hex 24)"
  migration="$(openssl rand -hex 24)"
  runtime="$(openssl rand -hex 24)"
  encryption="$(openssl rand -base64 32 | tr -d '\n')"
  cat > "$state/db.env" <<ENV
POSTGRES_USER=postgres
POSTGRES_DB=postgres
POSTGRES_PASSWORD=$pg_password
POSTGRES_HOST_AUTH_METHOD=scram-sha-256
BILLING_MIGRATION_PASSWORD=$migration
BILLING_RUNTIME_PASSWORD=$runtime
ENV
  cat > "$state/app.env" <<ENV
QUARKUS_PROFILE=test
QUARKUS_SCHEDULER_ENABLED=true
QUARKUS_HTTP_HOST=0.0.0.0
BILLING_MANAGEMENT_HOST=0.0.0.0
BILLING_MANAGEMENT_PORT=9000
BILLING_RUNTIME_USERNAME=billing_runtime
BILLING_RUNTIME_PASSWORD=$runtime
BILLING_REACTIVE_URL=postgresql://billing-db:5432/billing_local
BILLING_JDBC_URL=jdbc:postgresql://billing-db:5432/billing_local
BILLING_MIGRATION_USERNAME=billing_migrator
BILLING_MIGRATION_PASSWORD=$migration
BILLING_CERTIFICATE_KEY=$encryption
BILLING_OIDC_ISSUER=http://billing-fixtures:8181
BILLING_OIDC_AUDIENCE=billing-local-api
BILLING_SRI_RECEPTION_TEST_URL=http://billing-fixtures:8181/receive
BILLING_SRI_AUTHORIZATION_TEST_URL=http://billing-fixtures:8181/lookup
BILLING_SRI_RECEPTION_PRODUCTION_URL=http://billing-fixtures:8181/receive
BILLING_SRI_AUTHORIZATION_PRODUCTION_URL=http://billing-fixtures:8181/lookup
BILLING_JOB_TICK_INTERVAL=1s
BILLING_JOB_BATCH_SIZE=10
BILLING_JOB_LEASE_DURATION=PT60S
BILLING_JOB_MAX_FAILURES=5
BILLING_EMAIL_ENABLED=$mock_email
BILLING_MAIL_MOCK=true
ENV
  chmod 600 "$state/db.env" "$state/app.env"
}
exists() { "$engine" container inspect "$1" >/dev/null 2>&1; }
wait_http() {
  local url="$1" i
  for ((i=0;i<90;i++)); do
    if curl -fsS --max-time 3 "$url" >/dev/null 2>&1; then return; fi
    sleep 1
  done
  echo "Local readiness timed out: $url" >&2; exit 1
}
wait_db() {
  for ((i=0;i<60;i++)); do
    if "$engine" exec "$db" pg_isready -U postgres -d postgres >/dev/null 2>&1; then return; fi
    sleep 1
  done
  echo "Disposable PostgreSQL did not start." >&2; exit 1
}
up() {
  write_env
  "$engine" image inspect "$app_image" >/dev/null 2>&1 && "$engine" image inspect "$fixture_image" >/dev/null 2>&1 || build
  "$engine" network inspect "$network" >/dev/null 2>&1 || "$engine" network create "$network"
  "$engine" volume inspect "$volume" >/dev/null 2>&1 || "$engine" volume create "$volume"
  if exists "$db"; then "$engine" start "$db"; else
    "$engine" run -d --name "$db" --network "$network" --network-alias billing-db \
      --env-file "$state/db.env" -v "$volume:/var/lib/postgresql" "$pg_image"
  fi
  wait_db
  "$engine" exec -i "$db" bash -lc 'export PGUSER=postgres PGPASSWORD="$POSTGRES_PASSWORD"; bash -s' < scripts/setup-local-db.sh
  if exists "$fixtures"; then "$engine" start "$fixtures"; else
    "$engine" run -d --name "$fixtures" --network "$network" --network-alias billing-fixtures \
      -e BILLING_FIXTURE_BIND=0.0.0.0 -e BILLING_FIXTURE_ISSUER=http://billing-fixtures:8181 \
      -p "127.0.0.1:$fixture_port:8181" "$fixture_image"
  fi
  wait_http "http://127.0.0.1:$fixture_port/ready"
  if exists "$app"; then "$engine" start "$app"; else
    "$engine" run -d --name "$app" --network "$network" --env-file "$state/app.env" \
      -p "127.0.0.1:$app_port:8080" -p "127.0.0.1:$management_port:9000" "$app_image"
  fi
  wait_http "http://127.0.0.1:$management_port/q/health/ready"
  "$engine" exec -i "$db" bash -lc 'export PGPASSWORD="$BILLING_MIGRATION_PASSWORD"; psql -X -v ON_ERROR_STOP=1 -U billing_migrator -d billing_local' < scripts/seed-local-tenant.sql
  echo "Disposable billing stack ready (business $app_port; management $management_port; fixtures $fixture_port)."
}
down() {
  for name in "$app" "$fixtures" "$db"; do
    if exists "$name"; then "$engine" stop --time 15 "$name" >/dev/null || true; "$engine" rm "$name"; fi
  done
  if "$engine" network inspect "$network" >/dev/null 2>&1; then "$engine" network rm "$network"; fi
  echo "Local containers removed; database volume and environment retained."
}
case "${1:-}" in
  build) require_rootless; build ;;
  up) require_rootless; up ;;
  restart)
    require_rootless
    "$engine" restart --time 15 "$app"
    wait_http "http://127.0.0.1:$management_port/q/health/ready"
    echo "Billing app restarted without resetting PostgreSQL." ;;
  status)
    curl -fsS --max-time 4 "http://127.0.0.1:$management_port/q/health/ready"; echo ;;
  token)
    role="${2:-billing-admin}"; tenant="${3:-00000000-0000-4000-8000-000000000001}"
    curl -fsS --get --data-urlencode "role=$role" --data-urlencode "tenant=$tenant" \
      "http://127.0.0.1:$fixture_port/fixture/token" | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])' ;;
  down) require_rootless; down ;;
  reset)
    [[ "${2:-}" == --confirm-disposable ]] || { echo "Pass --confirm-disposable to remove synthetic data." >&2; exit 2; }
    require_rootless; down
    if "$engine" volume inspect "$volume" >/dev/null 2>&1; then "$engine" volume rm "$volume"; fi
    rm -f -- "$state/db.env" "$state/app.env"
    echo "Disposable database and matching environment removed." ;;
  *) echo "Usage: $0 {build|up|restart|status|token [role] [tenant]|down|reset --confirm-disposable}" >&2; exit 2 ;;
esac
