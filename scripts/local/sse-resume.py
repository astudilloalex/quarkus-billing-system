#!/usr/bin/env python3
"""Exercise ordered SSE resume before and after a disposable app restart.

Run with the same BILLING_LOCAL_* and BILLING_CONTAINER_ENGINE settings as
containers.sh. Pass only a synthetic invoice request from walkthrough.sh.
No token, certificate, SMTP content or database password is printed.
"""
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import urllib.parse
import uuid

ROOT = Path(__file__).resolve().parents[2]
ENGINE = os.environ.get("BILLING_CONTAINER_ENGINE", "podman")
PREFIX = os.environ.get("BILLING_LOCAL_PREFIX", "billing-local")
APP_PORT = int(os.environ.get("BILLING_LOCAL_APP_PORT", "8080"))
FIXTURE_PORT = int(os.environ.get("BILLING_LOCAL_FIXTURE_PORT", "8181"))
TENANT = "00000000-0000-4000-8000-000000000001"
EVENTS = "/api/v1/events"


def verify_disposable():
    assert ENGINE in ("podman", "docker") and re.fullmatch(r"[a-z][a-z0-9-]{0,40}", PREFIX)
    result = subprocess.run([ENGINE, "inspect", PREFIX + "-app"], check=True,
                            stdout=subprocess.PIPE, text=True, timeout=15)
    env = dict(item.split("=", 1) for item in json.loads(result.stdout)[0]["Config"]["Env"] if "=" in item)
    assert env.get("QUARKUS_PROFILE") == "test", "Not the disposable fixture profile."
    for environment in ("TEST", "PRODUCTION"):
        assert env.get("BILLING_SRI_RECEPTION_" + environment + "_URL") == "http://billing-fixtures:8181/receive"
        assert env.get("BILLING_SRI_AUTHORIZATION_" + environment + "_URL") == "http://billing-fixtures:8181/lookup"


def request(port, method, path, token=None, payload=None, headers=None, expected=200):
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=12)
    try:
        values = dict(headers or {})
        if token:
            values["Authorization"] = "Bearer " + token
        body = None
        if payload is not None:
            values["Content-Type"] = "application/json"
            body = json.dumps(payload).encode("utf-8")
        connection.request(method, path, body=body, headers=values)
        response = connection.getresponse()
        assert response.status == expected, f"{method} {path}: HTTP {response.status}, expected {expected}"
        return json.loads(response.read())
    finally:
        connection.close()


def token(role):
    path = "/fixture/token?" + urllib.parse.urlencode({"tenant": TENANT, "role": role})
    return request(FIXTURE_PORT, "GET", path)["access_token"]


class Stream:
    def __init__(self, bearer, cursor=None):
        self.connection = http.client.HTTPConnection("127.0.0.1", APP_PORT, timeout=20)
        headers = {"Accept": "text/event-stream", "Authorization": "Bearer " + bearer}
        if cursor:
            headers["Last-Event-ID"] = cursor
        self.connection.request("GET", EVENTS, headers=headers)
        self.response = self.connection.getresponse()
        assert self.response.status == 200
        assert self.response.getheader("Content-Type").startswith("text/event-stream")
        assert self.response.getheader("Cache-Control") == "no-store"

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.response.close()
        self.connection.close()

    def frame(self):
        fields, data, comment = {}, [], None
        while True:
            raw = self.response.readline()
            assert raw, "SSE ended unexpectedly."
            line = raw.rstrip(b"\r\n")
            if not line:
                if fields or data or comment is not None:
                    return fields.get("id"), fields.get("event"), b"\n".join(data) if data else None, comment
                continue
            name, _, value = line.partition(b":")
            if value.startswith(b" "):
                value = value[1:]
            if not name:
                comment = value.decode()
            elif name == b"data":
                data.append(value)
            else:
                fields[name.decode()] = value.decode()

    def event(self):
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            event_id, name, data, comment = self.frame()
            if event_id:
                assert comment is None and name and data
                return str(uuid.UUID(event_id)), name, data
            assert (event_id, name, data, comment) == (None, None, None, "heartbeat")
        raise AssertionError("Expected event did not arrive.")

    def heartbeat(self):
        assert self.frame() == (None, None, None, "heartbeat")


def submit(writer, payload):
    result = request(APP_PORT, "POST", "/api/v1/invoices", writer, payload,
                     {"Idempotency-Key": "local-sse-" + str(uuid.uuid4())}, 202)
    return str(uuid.UUID(result["id"]))


def final_state(writer, document):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        detail = request(APP_PORT, "GET", "/api/v1/documents/" + document, writer)
        if detail["status"] == "AUTHORIZED":
            return "AUTHORIZED"
        if detail["status"] == "REVIEW_REQUIRED":
            assert detail["reviewReason"] == "Verified local fiscal preparation is unavailable."
            return "REVIEW_REQUIRED"
        assert detail["status"] not in ("REJECTED", "CANCELLED")
        time.sleep(0.2)
    raise AssertionError("Local fixture did not settle.")


def persisted_after(cursor):
    # Cursor comes from the server and is normalized to a UUID.
    cursor = str(uuid.UUID(cursor))
    sql = (
        "SELECT id,event_type,encode(payload,'hex') FROM billing.document_events "
        f"WHERE tenant_id='{TENANT}' AND position>(SELECT position FROM billing.document_events "
        f"WHERE tenant_id='{TENANT}' AND id='{cursor}') ORDER BY position;\n"
    )
    process = subprocess.run([ENGINE, "exec", "-i", PREFIX + "-db", "bash", "-lc",
                              'export PGPASSWORD="$BILLING_RUNTIME_PASSWORD"; psql -X -U billing_runtime -d billing_local -At -F "|" -v ON_ERROR_STOP=1'],
                             input=sql, text=True, stdout=subprocess.PIPE, check=True, timeout=20)
    return [(str(uuid.UUID(i)), name, bytes.fromhex(data))
            for i, name, data in (line.split("|") for line in process.stdout.splitlines() if line)]


def replay(bearer, cursor, expected):
    with Stream(bearer, cursor) as stream:
        actual = [stream.event() for _ in expected]
        assert actual == expected, "Replay differs from the persisted order or bytes."
        stream.heartbeat()
    return len(actual)


def main():
    assert len(sys.argv) == 2, "Pass the synthetic invoice-request.json path."
    verify_disposable()
    payload = json.loads(Path(sys.argv[1]).read_text())
    writer, reader = token("billing-writer"), token("billing-reader")
    before = request(FIXTURE_PORT, "GET", "/fixture/counters")
    with Stream(reader) as stream:
        document_a = submit(writer, payload)
        first = stream.event()
        assert first[1] == "document.queued"
        assert json.loads(first[2])["documentId"] == document_a
        cursor = first[0]
    state_a = final_state(writer, document_a)
    document_b = submit(writer, payload)
    state_b = final_state(writer, document_b)
    document_c = submit(writer, payload)
    state_c = final_state(writer, document_c)
    expected = persisted_after(cursor)
    assert len(expected) >= 2
    assert {json.loads(item[2])["documentId"] for item in expected} == {document_a, document_b, document_c}
    assert replay(reader, cursor, expected) == len(expected)
    print(f"Pre-restart replay: {len(expected)} events, exact PostgreSQL bytes/order, followed by idle heartbeat.", flush=True)
    subprocess.run([str(ROOT / "scripts/local/containers.sh"), "restart"], cwd=ROOT,
                   check=True, timeout=130)
    assert persisted_after(cursor) == expected
    assert replay(reader, cursor, expected) == len(expected)
    print(f"Post-restart replay: {len(expected)} identical events, followed by idle heartbeat.", flush=True)
    after = request(FIXTURE_PORT, "GET", "/fixture/counters")
    if state_a == state_b == state_c == "REVIEW_REQUIRED":
        assert before == after, "The fail-closed fiscal gate must make zero SOAP calls."
        print("All three synthetic documents stopped at the official-schema gate; zero SOAP calls.")
    else:
        assert state_a == state_b == state_c == "AUTHORIZED"
        assert after["receptions"] - before["receptions"] == 3
        print("Three synthetic local authorizations, one reception each.")
    print("SSE resume and app restart verification passed.")


if __name__ == "__main__":
    main()
