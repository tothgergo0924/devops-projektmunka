#!/usr/bin/env python3
"""Experiment 1: the pod that processes a large import crashes.

1. Uploads a large CSV (made by tools/gen_csv.py perf) as a new user.
2. When the import is running, kills the Java process of the pod that processes it with
   SIGKILL, from the kind node. The pod cannot hand the job back: this is a real crash.
3. Measures when an instance takes the job over (after the 60 s heartbeat timeout) and when
   the import finishes, then checks the result against the generator's .expected.json and
   counts the stored rows in the database (no row may be missing or stored twice).

Run in WSL, in the repository root, while the kind cluster is up:

  python3 tools/gen_csv.py perf --rows 1000000 --out samples/perf/perf-1m.csv
  python3 tests/experiments/pod_crash.py samples/perf/perf-1m.csv
"""
from __future__ import annotations

import argparse
import json
import subprocess
import sys
import time
import urllib.request
import uuid
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from e2e import new_user  # noqa: E402  (same registration and JSON calls as the e2e test)

NODE = "kiadasfigyelo-control-plane"  # the kind node, a Docker container


def log(message: str) -> None:
    print(f"{datetime.now():%H:%M:%S}  {message}", flush=True)


def sh(*args: str) -> str:
    return subprocess.run(args, check=True, capture_output=True, text=True).stdout.strip()


def sql(namespace: str, query: str) -> str:
    return sh("kubectl", "-n", namespace, "exec", "deploy/postgres", "--",
              "psql", "-U", "expense", "-d", "expense", "-Atc", query)


def upload(client, path: Path) -> dict:
    boundary = "exp" + uuid.uuid4().hex
    body = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{path.name}"\r\n'
            f"Content-Type: text/csv\r\n\r\n").encode() + path.read_bytes() + f"\r\n--{boundary}--\r\n".encode()
    request = urllib.request.Request(client.base_url + "/api/imports", data=body, method="POST")
    request.add_header("Authorization", client.auth)
    request.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    with urllib.request.urlopen(request, timeout=600) as response:
        return json.loads(response.read())


def job_state(client, job_id: int) -> dict | None:
    """The job as the API returns it; None if the request failed (e.g. it hit the crashed pod)."""
    try:
        status, body = client.json("GET", f"/api/imports/{job_id}")
        return body if status == 200 else None
    except OSError:
        return None


def owner_pod(namespace: str, job_id: int) -> str:
    """The pod that holds the job: the worker id is the pod name plus a random suffix."""
    locked_by = sql(namespace, f"select locked_by from import_job where id = {job_id}")
    for name in sh("kubectl", "-n", namespace, "get", "pods", "-l", "app=kiadasfigyelo", "-o", "name").split():
        pod = name.removeprefix("pod/")
        if locked_by.startswith(pod + "-"):
            return pod
    raise SystemExit(f"No pod found for worker {locked_by!r}")


def restarts(namespace: str, pod: str) -> int:
    return int(sh("kubectl", "-n", namespace, "get", "pod", pod,
                  "-o", "jsonpath={.status.containerStatuses[0].restartCount}") or 0)


def crash(pod: str) -> None:
    """SIGKILL the pod's Java process from the node: no graceful shutdown, like a real crash."""
    script = ('for d in /proc/[0-9]*; do '
              '[ "$(cat $d/comm 2>/dev/null)" = java ] && grep -qz "HOSTNAME=$POD" $d/environ 2>/dev/null '
              '&& kill -9 "${d#/proc/}" && echo "${d#/proc/}"; done; true')
    if not sh("docker", "exec", "-e", f"POD={pod}", NODE, "sh", "-c", script):
        raise SystemExit(f"The Java process of {pod} was not found")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("file", type=Path, help="a CSV made by tools/gen_csv.py perf")
    parser.add_argument("--namespace", default="staging")
    parser.add_argument("--base-url", default="http://localhost:8081")
    parser.add_argument("--kill-at", type=float, default=0.1, help="crash when this share of the parts is done")
    args = parser.parse_args()
    expected = json.loads(args.file.with_suffix(".expected.json").read_text())["expected"]

    client = new_user(args.base_url)
    log(f"Uploading {args.file.name} ({args.file.stat().st_size / 1e6:.0f} MB)")
    job_id = upload(client, args.file)["id"]
    log(f"Upload done, import job {job_id}")

    while True:
        job = job_state(client, job_id)
        if job and job["status"] == "RUNNING" and job["nextPart"] >= max(1, int(job["partCount"] * args.kill_at)):
            break
        if job and job["status"] not in ("QUEUED", "RUNNING"):
            raise SystemExit(f"The import ended before the crash: {job['status']}")
        time.sleep(0.5)

    pod = owner_pod(args.namespace, job_id)
    restarts_before = restarts(args.namespace, pod)
    crash(pod)
    crashed_at = time.monotonic()
    log(f"CRASH: killed the Java process of {pod} at part {job['nextPart']}/{job['partCount']}")

    taken_over = None
    while True:
        job = job_state(client, job_id)
        if job and taken_over is None and job["attempts"] >= 2:
            taken_over = time.monotonic() - crashed_at
            log(f"TAKE-OVER {taken_over:.0f} s after the crash: attempt {job['attempts']}, "
                f"continues at part {job['nextPart']}/{job['partCount']}")
        if job and job["status"] not in ("QUEUED", "RUNNING"):
            break
        time.sleep(1)
    log(f"FINISHED {time.monotonic() - crashed_at:.0f} s after the crash: {job['status']}")

    stored, distinct = sql(args.namespace, "select count(*), count(distinct fingerprint) from bank_transaction "
                                           f"where job_id = {job_id}").split("|")
    results = [
        ("status", job["status"], expected["status"]),
        ("total rows", job["totalRows"], expected["total_rows"]),
        ("imported rows", job["importedRows"], expected["imported"]),
        ("duplicate rows", job["duplicateRows"], expected["duplicates"]),
        ("error rows", job["errorRows"], expected["errors"]),
        ("rows in the database", int(stored), expected["imported"]),
        ("distinct rows in the database", int(distinct), expected["imported"]),
    ]
    print()
    print(f"{'':32}{'actual':>12}{'expected':>12}")
    for name, actual, wanted in results:
        print(f"{name:32}{actual!s:>12}{wanted!s:>12}  {'OK' if actual == wanted else 'DIFFERENT'}")
    print(f"\nKubernetes restarted the crashed pod {pod} "
          f"{restarts(args.namespace, pod) - restarts_before} time(s) during the experiment.")
    passed = all(actual == wanted for _, actual, wanted in results)
    print("RESULT:", "PASSED" if passed else "FAILED")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
