# Runbooks

One page per alert or failure mode. Each follows the same shape: **Symptom, Impact, Diagnose, Fix, Verify, Follow-up**.
Commands run from the repository root against the compose stack; service names are `app`, `postgres`, `floci`,
`prometheus`, `grafana`. Prometheus alert rules live in `ops/alerts.yml` and link to these pages by name.

| Runbook | Trigger |
| --- | --- |
| [Outbox backlog](outbox-backlog.md) | alert `OutboxBacklog`: `outbox_pending` above 100 for 1 minute |
| [Projection lag high](projection-lag-high.md) | alert `ProjectionLagHigh`: p95 `projection_lag_seconds` above 5 s for 2 minutes |
| [Notification dead letters](notification-dead-letters.md) | alert `NotificationDeadLetters`: `notifications_dead_total` increasing |
| [App unhealthy or restarting](app-unhealthy.md) | `/health` not UP, container restarting, searches failing |
| [LLM parser falling back](llm-parser-fallback.md) | `query_parse_llm_total` with `result` other than `ok` |
| [Deploy, canary and rollback](deploy-and-rollback.md) | releasing or reverting a version (CD has never run) |

Status of this material: the commands marked **(verified)** were run against the local stack. Everything else is reasoned
from the code and has not been exercised under real failure. Fix the page when you learn better.
