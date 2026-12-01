# ADR 0003: Observability as a feature
**Decision**: Telemetry port with Micrometer/Prometheus, Grafana dashboard provisioned from the repo, structured alert log lines, per-alert "why matched". SLO: p95 post-to-alert under 60 s.
**Alarms**: Prometheus rules in `ops/alerts.yml` page on read-model drift (`outbox_pending`, `projection_lag_seconds` p95) and ticket on dead-lettered notifications (`notifications_dead_total`). Rule syntax is checked in CI with `promtool`; whether the rules fire under real failure is not yet exercised.
**Next**: OpenTelemetry traces (T16).
