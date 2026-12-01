#!/usr/bin/env bash
# Placeholder gate: in production this queries Cloud Monitoring for the canary revision
# (alert_latency p95 < 60s, 5xx rate < 1%) over 10 minutes and exits non-zero to roll back.
set -euo pipefail
echo "canary check: wire to Cloud Monitoring MQL for revision tag 'canary' (see docs/adr/0004-ci-cd.md)"
