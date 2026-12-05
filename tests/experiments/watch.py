#!/usr/bin/env python3
"""Prints the state of an environment every 10 seconds, for experiment 2 (bad release and
rollback): the Git commit Argo CD has deployed, the ready pods, the API error rate of the
last minute and the state of the ApiErrorRateHigh alert. Stop it with Ctrl+C.

Run in WSL, in the repository root:

  python3 tests/experiments/watch.py | tee docs/bizonyitekok/kiserlet2-idovonal.txt
"""
from __future__ import annotations

import argparse
import json
import subprocess
import time
import urllib.parse
import urllib.request
from datetime import datetime


def kubectl(*args: str) -> str:
    result = subprocess.run(["kubectl", *args], capture_output=True, text=True)
    return result.stdout.strip() if result.returncode == 0 else "?"


def prometheus(url: str, query: str) -> list:
    with urllib.request.urlopen(f"{url}/api/v1/query?{urllib.parse.urlencode({'query': query})}", timeout=10) as r:
        return json.load(r)["data"]["result"]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--namespace", default="staging")
    parser.add_argument("--prometheus", default="http://localhost:9090")
    parser.add_argument("--every", type=float, default=10)
    args = parser.parse_args()
    ns = args.namespace
    api = f'namespace="{ns}", uri=~"/api/.*"'
    error_rate = (f'sum(rate(http_server_requests_seconds_count{{{api}, status=~"5.."}}[1m])) '
                  f'/ sum(rate(http_server_requests_seconds_count{{{api}}}[1m]))')

    print("time      deployed  argo cd          pods  5xx (1 min)  alert ApiErrorRateHigh", flush=True)
    while True:
        revision = kubectl("-n", "argocd", "get", "application", f"kiadasfigyelo-{ns}",
                           "-o", "jsonpath={.status.sync.revision}")[:7]
        argo = kubectl("-n", "argocd", "get", "application", f"kiadasfigyelo-{ns}",
                       "-o", "jsonpath={.status.sync.status}/{.status.health.status}")
        pods = kubectl("-n", ns, "get", "deployment", "kiadasfigyelo",
                       "-o", "jsonpath={.status.readyReplicas}/{.spec.replicas}")
        try:
            rate = prometheus(args.prometheus, error_rate)
            value = float(rate[0]["value"][1]) if rate else 0.0
            errors = f"{value:.1%}" if value == value else "-"  # NaN: no requests at all
            alerts = prometheus(args.prometheus, f'ALERTS{{alertname="ApiErrorRateHigh", namespace="{ns}"}}')
            alert = alerts[0]["metric"]["alertstate"] if alerts else "-"
        except OSError:
            errors, alert = "?", "?"
        print(f"{datetime.now():%H:%M:%S}  {revision:8}  {argo:15}  {pods:4}  {errors:>11}  {alert}", flush=True)
        time.sleep(args.every)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
