#!/usr/bin/env bash
# Synthetic local fixture walkthrough only; never invoke against an external SRI.
set -euo pipefail
umask 077
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$root"
mode="${1:---gate-only}"
[[ "$mode" == --full || "$mode" == --gate-only ]] || { echo "Use --full or --gate-only." >&2; exit 2; }
engine="${BILLING_CONTAINER_ENGINE:-podman}"
[[ "$engine" == podman || "$engine" == docker ]] || exit 2
prefix="${BILLING_LOCAL_PREFIX:-billing-local}"
base="http://127.0.0.1:${BILLING_LOCAL_APP_PORT:-8080}"
fixtures="http://127.0.0.1:${BILLING_LOCAL_FIXTURE_PORT:-8181}"
management="http://127.0.0.1:${BILLING_LOCAL_MANAGEMENT_PORT:-9000}"
run_id="$(python3 -c 'import uuid; print(uuid.uuid4())')"
out="${BILLING_LOCAL_STATE:-$root/.local-billing/$prefix}/walkthrough-$run_id"
mkdir -p "$out"
private="$(mktemp -d)"
trap 'rm -rf -- "$private"' EXIT
if [[ "$mode" == --full ]]; then
  command -v pdftotext >/dev/null || { echo "Install a local pdftotext reader for the full walkthrough." >&2; exit 2; }
  scripts/local/email-walkthrough.sh --check
fi
curl -fsS --max-time 5 "$fixtures/ready" >/dev/null
curl -fsS --max-time 5 "$management/q/health/ready" >/dev/null
admin="$(scripts/local/containers.sh token billing-admin)"
writer="$(scripts/local/containers.sh token billing-writer)"
json_field() { python3 -c 'import json,sys; v=json.load(open(sys.argv[1]))[sys.argv[2]]; print(v if v is not None else "")' "$1" "$2"; }
request() {
  local expected="$1" token="$2" method="$3" path="$4" target="$5"; shift 5
  local code
  code="$(curl -sS --max-time 30 -o "$target" -w '%{http_code}' -X "$method" -H "Authorization: Bearer $token" "$@" "$base$path")"
  if [[ "$code" != "$expected" ]]; then
    echo "$method $path: expected HTTP $expected, got $code. Inspect the local fixture response in $target." >&2; exit 1
  fi
  echo "$method $path -> $code"
}
# Compare the running OpenAPI with the exact routes used by this guide.
curl -fsS --max-time 10 -H 'Accept: application/json' "$base/q/openapi?format=json" > "$out/openapi.json"
python3 - "$out/openapi.json" <<'PY'
import json,sys
p=json.load(open(sys.argv[1]))["paths"]
for route in ["invoices","invoices/preview","credit-notes","debit-notes","withholding-certificates","dispatch-guides",
              "documents","documents/{id}","documents/{id}/artifacts/{kind}","documents/{id}/cancel",
              "documents/{id}/reconcile","webhooks","audit-events","purchase-settlements",
              "documents/{id}/email-deliveries","documents/{id}/email-deliveries/{deliveryId}","events"]:
    assert "/api/v1/"+route in p, route
print("Generated OpenAPI matches core and optional guide paths.")
PY
# A new synthetic issuer for this disposable run; no real RUC is verified or used.
ruc="$(python3 -c 'import secrets; print("01"+str(secrets.randbelow(10**11)).zfill(11))')"
request 201 "$admin" POST /api/v1/issuers "$out/issuer.json" -H 'Content-Type: application/json' \
  -d "{\"taxId\":\"$ruc\",\"legalName\":\"Synthetic local issuer\",\"headOfficeAddress\":\"Cuenca fixture\",\"environment\":\"TEST\"}"
issuer="$(json_field "$out/issuer.json" id)"
request 201 "$admin" POST "/api/v1/issuers/$issuer/establishments" "$out/establishment.json" \
  -H 'Content-Type: application/json' -d '{"code":"001","address":"Cuenca fixture"}'
establishment="$(json_field "$out/establishment.json" id)"
request 201 "$admin" POST "/api/v1/establishments/$establishment/emission-points" "$out/point.json" \
  -H 'Content-Type: application/json' -d '{"code":"002","description":"Disposable point"}'
point="$(json_field "$out/point.json" id)"
password="$(openssl rand -hex 24)"
keytool -genkeypair -alias local-fixture -keyalg RSA -keysize 2048 -dname 'CN=Synthetic local signer' -validity 365 \
  -storetype PKCS12 -keystore "$private/local.p12" -storepass "$password" -keypass "$password" -noprompt >/dev/null 2>&1
request 201 "$admin" POST "/api/v1/issuers/$issuer/certificates" "$out/certificate-metadata.json" \
  -F "file=@$private/local.p12" -F "password=$password"
unset password
rm -f -- "$private/local.p12"
# Active foreign tenant, not merely an unknown/disabled token.
"$engine" exec -i "$prefix-db" bash -lc 'export PGPASSWORD="$BILLING_MIGRATION_PASSWORD"; psql -X -U billing_migrator -d billing_local -v ON_ERROR_STOP=1' <<'SQL'
INSERT INTO billing.tenants(id,display_name,active)
VALUES ('00000000-0000-4000-8000-000000000002','Foreign synthetic tenant',true)
ON CONFLICT (id) DO NOTHING;
SQL
foreign="$(scripts/local/containers.sh token billing-reader 00000000-0000-4000-8000-000000000002)"

prepare_fixture() {
  python3 - "$root/docs/fixtures/$1" "$2" "$issuer" "$point" <<'PY'
import json,sys
d=json.load(open(sys.argv[1]));d["issuerId"]=sys.argv[3];d["emissionPointId"]=sys.argv[4]
with open(sys.argv[2],"w") as f:json.dump(d,f,ensure_ascii=False)
PY
}
prepare_fixture invoice-mixed.json "$out/invoice-request.json"
python3 - "$out/invoice-request.json" "$private/preview.json" <<'PY'
import json,sys
d=json.load(open(sys.argv[1]));d["previewSequence"]="000000042"
json.dump(d,open(sys.argv[2],"w"))
PY
if [[ "$mode" == --full ]]; then
  request 200 "$writer" POST /api/v1/invoices/preview "$out/preview.xml" -H 'Content-Type: application/json' --data-binary "@$private/preview.json"
else
  request 503 "$writer" POST /api/v1/invoices/preview "$out/preview-gate.json" -H 'Content-Type: application/json' --data-binary "@$private/preview.json"
  [[ "$(json_field "$out/preview-gate.json" code)" == FISCAL_CONTRACT_UNAVAILABLE ]]
fi

submit() {
  local label="$1" route="$2" body="$3"
  request 202 "$writer" POST "/api/v1/$route" "$out/$label-accepted.json" \
    -H 'Content-Type: application/json' -H "Idempotency-Key: $run_id-$label" --data-binary "@$body" -D "$private/location.headers"
  doc="$(json_field "$out/$label-accepted.json" id)"; key="$(json_field "$out/$label-accepted.json" accessKey)"
  grep -i '^location:' "$private/location.headers" | grep -q "/api/v1/documents/$doc"
}
wait_state() {
  local expected="$1" target="$2" state i
  for ((i=0;i<120;i++)); do
    curl -fsS --max-time 5 -H "Authorization: Bearer $writer" "$base/api/v1/documents/$doc" > "$target"
    state="$(json_field "$target" status)"
    if [[ "$state" == "$expected" ]]; then echo "Document reached $state."; return; fi
    if [[ "$state" =~ ^(AUTHORIZED|REJECTED|REVIEW_REQUIRED|CANCELLED)$ ]]; then
      echo "Unexpected final state $state; expected $expected." >&2; exit 1
    fi
    sleep 1
  done
  echo "Document did not reach $expected." >&2; exit 1
}
download_authorization() {
  local label="$1" root_name="$2" i code
  request 200 "$writer" GET "/api/v1/documents/$doc/artifacts/authorized-xml" "$out/$label-authorized.xml"
  request 200 "$writer" GET "/api/v1/documents/$doc/artifacts/signed-xml" "$out/$label-signed.xml"
  for ((i=0;i<60;i++)); do
    code="$(curl -sS --max-time 5 -o "$out/$label.pdf" -w '%{http_code}' -H "Authorization: Bearer $writer" "$base/api/v1/documents/$doc/artifacts/ride-pdf")"
    [[ "$code" == 200 ]] && break
    [[ "$code" == 404 ]] || { echo "Unexpected RIDE HTTP $code" >&2; exit 1; }
    sleep 1
  done
  [[ "$code" == 200 ]] || { echo "RIDE did not become ready." >&2; exit 1; }
  python3 - "$out/$label-authorized.xml" "$root_name" "$key" <<'PY'
import sys,xml.etree.ElementTree as ET
wrapper=ET.parse(sys.argv[1]).getroot()
assert wrapper.findtext("estado")=="AUTORIZADO"
assert wrapper.findtext("numeroAutorizacion")==sys.argv[3]
document=ET.fromstring(wrapper.findtext("comprobante"))
assert document.tag==sys.argv[2]
assert document.findtext("infoTributaria/claveAcceso")==sys.argv[3]
print("Authorization wrapper, embedded XML root and access key matched.")
PY
  pdftotext "$out/$label.pdf" "$out/$label-pdf.txt"
  grep -Fq "$key" "$out/$label-pdf.txt"
  echo "RIDE text contains the exact access key."
}
curl -fsS "$fixtures/fixture/counters" > "$out/counters-before.json"
submit invoice invoices "$out/invoice-request.json"; invoice_doc="$doc"; invoice_key="$key"
if [[ "$mode" == --full ]]; then
  wait_state AUTHORIZED "$out/invoice-detail.json"
  download_authorization invoice factura
else
  wait_state REVIEW_REQUIRED "$out/invoice-detail.json"
  [[ "$(json_field "$out/invoice-detail.json" reviewReason)" == "Verified local fiscal preparation is unavailable." ]]
  for kind in signed-xml authorized-xml ride-pdf; do
    request 404 "$writer" GET "/api/v1/documents/$doc/artifacts/$kind" "$out/gate-$kind.json"
  done
fi
request 202 "$writer" POST /api/v1/invoices "$out/invoice-replay.json" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $run_id-invoice" --data-binary "@$out/invoice-request.json"
[[ "$(json_field "$out/invoice-replay.json" id)" == "$invoice_doc" ]]
[[ "$(json_field "$out/invoice-replay.json" accessKey)" == "$invoice_key" ]]
request 404 "$foreign" GET "/api/v1/documents/$invoice_doc" "$out/foreign.json"
if [[ "$mode" == --full ]]; then
  for spec in 'credit-note credit-notes credit-note-zero.json notaCredito' \
              'debit-note debit-notes debit-note-zero.json notaDebito' \
              'withholding withholding-certificates withholding-domestic.json comprobanteRetencion' \
              'guide dispatch-guides dispatch-guide.json guiaRemision' \
              'purchase purchase-settlements purchase-settlement.json liquidacionCompra'; do
    read -r label route fixture xml_root <<< "$spec"
    prepare_fixture "$fixture" "$out/$label-request.json"
    submit "$label" "$route" "$out/$label-request.json"
    wait_state AUTHORIZED "$out/$label-detail.json"
    download_authorization "$label" "$xml_root"
  done
  curl -fsS -X POST "$fixtures/fixture/reject-next" >/dev/null
  submit rejected invoices "$out/invoice-request.json"
  wait_state REJECTED "$out/rejected-detail.json"
  python3 - "$out/rejected-detail.json" <<'PY'
import json,sys
messages=json.load(open(sys.argv[1]))["sriMessages"]
assert any(m["code"]=="35" for m in messages),messages
print("Retained original synthetic SRI refusal.")
PY
fi
curl -fsS "$fixtures/fixture/counters" > "$out/counters-after.json"
python3 - "$mode" "$out/counters-before.json" "$out/counters-after.json" <<'PY'
import json,sys
before=json.load(open(sys.argv[2]));after=json.load(open(sys.argv[3]))
if sys.argv[1]=="--gate-only": assert before==after,(before,after)
else: assert after["receptions"]-before["receptions"]==7,(before,after)
print("Local SOAP counter checks passed.")
PY
request 200 "$admin" GET /api/v1/audit-events "$out/audit.json"
echo "Evidence retained at $out"
if [[ "$mode" == --gate-only ]]; then
  echo "FAIL-CLOSED GATE VERIFIED; full official-schema issuance and authorized PDF walkthrough remain outstanding."
else
  scripts/local/email-walkthrough.sh "$invoice_doc"
  python3 scripts/local/sse-resume.py "$out/invoice-request.json"
  echo "Full six-type synthetic issuance, rejection, replay, artifact, mock-email and durable SSE restart walkthrough passed."
fi
