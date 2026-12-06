#!/usr/bin/env bash
# Explicit synthetic mail receipt check. Refuses to use any real SMTP transport.
set -euo pipefail
umask 077
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$root"
engine="${BILLING_CONTAINER_ENGINE:-podman}"
prefix="${BILLING_LOCAL_PREFIX:-billing-local}"
[[ "$engine" == podman || "$engine" == docker ]] || exit 2
[[ "$prefix" =~ ^[a-z][a-z0-9-]{0,40}$ ]] || exit 2
# Inspect only the disposable container's settings, never print the environment.
if ! "$engine" inspect "$prefix-app" | python3 -c '
import json,sys
env=dict(x.split("=",1) for x in json.load(sys.stdin)[0]["Config"]["Env"] if "=" in x)
sys.exit(0 if env.get("QUARKUS_PROFILE")=="test" and
  env.get("BILLING_EMAIL_ENABLED")=="true" and env.get("BILLING_MAIL_MOCK")=="true" else 1)
'; then
  echo "Full local email checks require the disposable test profile, explicitly enabled email and explicit mock transport." >&2
  exit 2
fi
[[ "${1:-}" != --check ]] || exit 0
document="${1:?Pass a synthetic authorized document ID.}"
[[ "$document" =~ ^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$ ]] || exit 2
base="http://127.0.0.1:${BILLING_LOCAL_APP_PORT:-8080}/api/v1"
writer="$(scripts/local/containers.sh token billing-writer)"
reader="$(scripts/local/containers.sh token billing-reader)"
private="$(mktemp -d)"
trap 'rm -rf -- "$private"' EXIT
key="local-email-$(python3 -c 'import uuid; print(uuid.uuid4())')"
path="$base/documents/$document/email-deliveries"
post() {
  local destination="$1" code
  code="$(curl -sS --max-time 10 -o "$destination" -w '%{http_code}' -X POST \
    -H "Authorization: Bearer $writer" -H "Idempotency-Key: $key" "$path")"
  [[ "$code" == 202 ]]
}
post "$private/first.json"; post "$private/replay.json"
delivery="$(python3 - "$private/first.json" "$private/replay.json" <<'PY'
import json,sys,uuid
a,b=[json.load(open(f)) for f in sys.argv[1:]]
assert a["id"]==b["id"] and a["documentId"]==b["documentId"]
print(uuid.UUID(a["id"]))
PY
)"
for ((i=0;i<60;i++)); do
  curl -fsS --max-time 5 -H "Authorization: Bearer $reader" "$path/$delivery" > "$private/receipt.json"
  status="$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["status"])' "$private/receipt.json")"
  [[ "$status" == SENT ]] && break
  [[ "$status" == QUEUED ]] || { echo "Unexpected local mock delivery status: $status" >&2; exit 1; }
  sleep 1
done
[[ "$status" == SENT ]]
python3 - "$private/receipt.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1]))
assert d["attempts"]==1 and d["sentAt"] and d["messageId"]
assert "recipient" not in d and "idempotencyHash" not in d
PY
curl -fsS --max-time 5 -H "Authorization: Bearer $reader" "$base/documents/$document" > "$private/document.json"
python3 -c 'import json,sys; assert json.load(open(sys.argv[1]))["status"]=="AUTHORIZED"' "$private/document.json"
post "$private/after.json"
python3 - "$private/after.json" "$delivery" <<'PY'
import json,sys
d=json.load(open(sys.argv[1]));assert d["id"]==sys.argv[2] and d["status"]=="SENT"
PY
echo "Mock-only email: identical delivery on replay, SENT on one attempt; fiscal status unchanged."
