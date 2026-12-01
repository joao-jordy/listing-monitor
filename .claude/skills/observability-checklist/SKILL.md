---
name: observability-checklist
description: Checklist for making a new flow observable (metrics, logs, dashboard, SLO). Use before calling a feature done.
---

# Observability checklist

- [ ] Count and time the flow through the `Telemetry` port (names: `thing.action`, tags low-cardinality such as `ranker`, `category`).
- [ ] Latency timers use histograms so p95 works in Grafana (`Telemetry.time` already does).
- [ ] Failure path has its own counter (see `match.errors`).
- [ ] One structured log line per business event (see the alert JSON in `WebServer.notifier`), no PII beyond user id.
- [ ] A panel in `ops/grafana/dashboards/listing-monitor.json`, and an SLO/alert rule if users feel the failure.
- [ ] User-facing explanation where relevant (alert "why matched").
- [ ] Verify: `curl localhost:8080/metrics | grep <name>` after exercising the flow.
