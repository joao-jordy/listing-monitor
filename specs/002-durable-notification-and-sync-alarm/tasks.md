# Tasks: Durable notification and sync alarm

- [x] S01 Spec, plan, tasks (this folder); 001 plan updated with Postgres + outbox
- [x] S02 Ports `AlertQueue`, `Gateway`; `NotificationDispatcher` (idempotent, telemetry) with unit tests
- [x] S03 `AlertQueueMem` (retry, dead-letter count) and `PubSubAlertQueue` (dead-letter topic)
- [x] S04 `LogGateway` stub; composite notifier wiring in `Main` (QUEUE_ADAPTER=memory|gcp)
- [x] S05 Prometheus rules `ops/alerts.yml`, mounted in compose, validated with promtool
- [x] S06 Compose check: alerts delivered, dead-letter on failing gateway
- [ ] S07 (later) real channel + consent flow = T17; durable idempotency store when dispatcher scales out
