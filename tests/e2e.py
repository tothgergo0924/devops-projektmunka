#!/usr/bin/env python3
"""End-to-end check of a running Kiadásfigyelő, through its HTTP API only.

Runs the user flows of docs/terv.md against BASE_URL and compares the results with
samples/manifest.json. Every run registers new users, so it can run against any environment
(Compose, the Kubernetes staging/prod) repeatedly, without cleaning the database.

  python3 tests/e2e.py [--base-url http://localhost:8080] [--smoke] [--timeout 120]

--smoke runs only the short post-deployment check (frontend, health, one import, one rejected file).
Exit code 0 = every check passed. Standard library only.
"""
from __future__ import annotations

import argparse
import base64
import json
import sys
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

SAMPLES = Path(__file__).resolve().parent.parent / "samples"
MANIFEST = json.loads((SAMPLES / "manifest.json").read_text(encoding="utf-8"))


class Client:
    def __init__(self, base_url: str, username: str | None = None, password: str | None = None):
        self.base_url = base_url.rstrip("/")
        self.auth = None
        if username:
            token = base64.b64encode(f"{username}:{password}".encode()).decode()
            self.auth = f"Basic {token}"

    def request(self, method: str, path: str, body: bytes | None = None, content_type: str | None = None):
        req = urllib.request.Request(self.base_url + path, data=body, method=method)
        if self.auth:
            req.add_header("Authorization", self.auth)
        if content_type:
            req.add_header("Content-Type", content_type)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return resp.status, resp.read().decode("utf-8")
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode("utf-8", "replace")

    def json(self, method: str, path: str, payload=None):
        body = None if payload is None else json.dumps(payload).encode()
        status, text = self.request(method, path, body, "application/json" if body else None)
        return status, (json.loads(text) if text.strip().startswith(("{", "[")) else text)

    def upload(self, file_name: str):
        boundary = "e2e" + uuid.uuid4().hex
        data = (SAMPLES / file_name).read_bytes()
        body = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{file_name}\"\r\n"
                f"Content-Type: text/csv\r\n\r\n").encode() + data + f"\r\n--{boundary}--\r\n".encode()
        status, text = self.request("POST", "/api/imports", body, f"multipart/form-data; boundary={boundary}")
        return status, json.loads(text)


def new_user(base_url: str) -> Client:
    username = "e2e-" + uuid.uuid4().hex[:12]
    password = "pw-" + uuid.uuid4().hex
    status, _ = Client(base_url).json("POST", "/api/auth/register", {"username": username, "password": password})
    if status != 201:
        check(False, "register a new user", f"status {status}")
    return Client(base_url, username, password)


FAILURES: list[str] = []


def check(condition: bool, name: str, detail: str = "") -> bool:
    print(f"{'PASS' if condition else 'FAIL'}  {name}" + ("" if condition else f"  ({detail})"))
    if not condition:
        FAILURES.append(name)
    return condition


def wait_for_job(client: Client, job_id: int, timeout: float) -> dict:
    deadline = time.monotonic() + timeout
    while True:
        _, job = client.json("GET", f"/api/imports/{job_id}")
        if job["status"] not in ("UPLOADING", "QUEUED", "RUNNING") or time.monotonic() > deadline:
            return job
        time.sleep(0.5)


def import_and_check(client: Client, file_name: str, expected: dict, timeout: float, label: str) -> dict | None:
    status, job = client.upload(file_name)
    if not check(status == 202, f"{label}: upload accepted", f"status {status}: {job}"):
        return None
    job = wait_for_job(client, job["id"], timeout)
    for key, field in (("status", "status"), ("total_rows", "totalRows"), ("imported", "importedRows"),
                       ("duplicates", "duplicateRows"), ("errors", "errorRows")):
        if key in expected:
            check(job[field] == expected[key], f"{label}: {field} = {expected[key]}", f"got {job[field]}")
    return job


def flow_import(base_url: str, timeout: float) -> None:
    """F1: import a month, then the monthly summary matches the manifest."""
    client = new_user(base_url)
    file_name = "02-egy-honap-2026-08.csv"
    expected = MANIFEST["files"][file_name]["expected"]
    if import_and_check(client, file_name, expected, timeout, "F1 import") is None:
        return
    for month, by_currency in expected["monthly_totals"].items():
        _, summary = client.json("GET", f"/api/summary?month={month}")
        got = {t["currency"]: (t["count"], t["income"], t["expense"], t["net"]) for t in summary["totals"]}
        want = {c: (v["count"], v["income"], v["expense"], v["net"]) for c, v in by_currency.items()}
        check(got == want, f"F1 summary {month}", f"got {got}, want {want}")


def flow_rules(base_url: str, timeout: float) -> None:
    """F2: a rule categorizes the existing transactions; a manual category is kept."""
    client = new_user(base_url)
    import_and_check(client, "01-minimal.csv", MANIFEST["files"]["01-minimal.csv"]["expected"], timeout, "F2 import")
    _, food = client.json("POST", "/api/categories", {"name": "Élelmiszer"})
    _, fun = client.json("POST", "/api/categories", {"name": "Szórakozás"})
    status, _ = client.json("POST", "/api/rules", {"keyword": "lidl", "categoryId": food["id"]})
    check(status == 201, "F2 rule created", f"status {status}")
    _, rows = client.json("GET", "/api/transactions?month=2024-11")
    by_desc = {t["description"]: t for t in rows}
    check(by_desc["LIDL ARUHAZ 0012 BUDAPEST"]["categoryName"] == "Élelmiszer", "F2 rule applied to existing row")
    client.json("PATCH", f"/api/transactions/{by_desc['NETFLIX.COM']['id']}", {"categoryId": fun["id"]})
    client.json("POST", "/api/rules", {"keyword": "netflix", "categoryId": food["id"]})
    _, rows = client.json("GET", "/api/transactions?month=2024-11")
    netflix = next(t for t in rows if t["description"] == "NETFLIX.COM")
    check(netflix["categoryName"] == "Szórakozás", "F2 manual category kept", f"got {netflix['categoryName']}")


def flow_bad_file(base_url: str, timeout: float) -> None:
    """F3: bad rows are listed; the corrected file adds only the missing rows."""
    client = new_user(base_url)
    scenario = next(s for s in MANIFEST["scenarios"] if s["name"] == "hibas-majd-javitott")
    first, second = scenario["steps"]
    job = import_and_check(client, first["file"], first["expected"], timeout, "F3 file with bad rows")
    if job is not None:
        _, lines = client.json("GET", f"/api/imports/{job['id']}/errors")
        want = [(e["line"], e["code"]) for e in MANIFEST["files"][first["file"]]["expected"]["error_lines"]]
        check([(e["line"], e["code"]) for e in lines] == want, "F3 error lines match", f"got {lines}")
    import_and_check(client, second["file"], second["expected"], timeout, "F3 corrected file")


def flow_rejected_file(base_url: str) -> None:
    """A file with a missing column is rejected at once (422) with the reason."""
    client = new_user(base_url)
    status, body = client.upload("32-hianyzo-oszlop-a-fejlecben.csv")
    check(status == 422 and body.get("code") == "HEADER_INVALID", "rejected file: 422 HEADER_INVALID",
          f"status {status}: {body}")


def flow_isolation(base_url: str, timeout: float) -> None:
    """A user cannot see another user's import."""
    anna, bela = new_user(base_url), new_user(base_url)
    job = import_and_check(anna, "01-minimal.csv", MANIFEST["files"]["01-minimal.csv"]["expected"], timeout, "isolation import")
    if job is not None:
        status, _ = bela.json("GET", f"/api/imports/{job['id']}")
        check(status == 404, "isolation: other user's job is 404", f"status {status}")


def wait_until_ready(base_url: str, timeout: float) -> None:
    """The application may still be starting (e.g. right after `docker compose up`)."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            status, text = Client(base_url).request("GET", "/actuator/health/readiness")
            if status == 200 and '"UP"' in text:
                return
        except OSError:
            pass
        time.sleep(2)
    check(False, "application becomes ready", f"not ready within {timeout:.0f} s")


def basics(base_url: str) -> None:
    status, text = Client(base_url).request("GET", "/")
    check(status == 200 and "<app-root>" in text, "frontend is served", f"status {status}")
    status, text = Client(base_url).request("GET", "/importok")
    check(status == 200 and "<app-root>" in text, "Angular page opens directly", f"status {status}")
    status, text = Client(base_url).request("GET", "/actuator/health")
    check(status == 200 and '"UP"' in text, "health is UP", f"status {status}: {text[:200]}")
    status, _ = Client(base_url).request("GET", "/api/imports")
    check(status == 401, "API requires login", f"status {status}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--smoke", action="store_true", help="only the short post-deployment check")
    parser.add_argument("--timeout", type=float, default=120, help="seconds to wait for one import")
    args = parser.parse_args()

    wait_until_ready(args.base_url, args.timeout)
    if FAILURES:
        return 1
    basics(args.base_url)
    flow_import(args.base_url, args.timeout)
    flow_rejected_file(args.base_url)
    if not args.smoke:
        flow_rules(args.base_url, args.timeout)
        flow_bad_file(args.base_url, args.timeout)
        flow_isolation(args.base_url, args.timeout)

    print(f"\n{'OK' if not FAILURES else 'FAILED'}: {len(FAILURES)} failed check(s)")
    return 1 if FAILURES else 0


if __name__ == "__main__":
    sys.exit(main())
