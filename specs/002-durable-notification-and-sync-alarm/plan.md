# Plan: Durable notification and sync alarm

```
MatchService ─▶ Notifier (composite) ─▶ SSE toast            (fast path, unchanged)
                                    └─▶ AlertQueue.publish    Pub/Sub alert-notifications (memory: in-process)
AlertQueue.subscribe ─▶ NotificationDispatcher (idempotent) ─▶ Gateway (LogGateway stub; email/push later)
                         nack on failure ─▶ retry ─▶ dead-letter topic + notifications.dead counter
Prometheus rules (ops/alerts.yml): OutboxBacklog, ProjectionLagHigh, NotificationDeadLetters
```

## Decisions
- New ports `AlertQueue` and `Gateway`; `NotificationDispatcher` lives in `app/` and imports no adapter types.
- Pub/Sub, not SQS: stays GCP-only and reuses floci; the port makes SQS a drop-in.
- Idempotency key `queryId|listingId` (same as `Alerts.addIfAbsent`), kept in memory in the dispatcher; a durable
  key store is the upgrade when the dispatcher scales past one instance.
- Alarms are Prometheus rules on metrics that already exist (`outbox_pending`, `projection_lag_seconds`).

## Test strategy
Unit: dispatcher idempotency, retry then dead-letter with a failing gateway, in-memory queue. `promtool check rules`.
Compose: publish alerts, check `notifications_delivered_total`.
