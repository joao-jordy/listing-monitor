# Feature Spec: Durable notification and sync alarm

Source: `docs/diagrams/architecture-target.excalidraw` (target design). Gap analysis vs `specs/001-listing-monitor`.

## Problem
Today a matched alert is pushed straight to the SSE notifier inside `MatchService`. A slow or failing channel blocks
matching, and an app restart loses in-flight notifications. The read model (Lucene) can also drift from the catalog
with nobody alerted: only dashboards exist.

## Functional requirements
- FR-1 A matched alert is published to a durable alert queue (Pub/Sub `alert-notifications`); matching never waits on delivery.
- FR-2 A dispatcher consumes the queue and hands each alert to a `Gateway` port (email/push provider later; log stub now).
- FR-3 Delivery is idempotent per (query, listing): redelivery by the queue never produces a second notification.
- FR-4 Delivery failures are retried by the queue; after the max attempts the message goes to a dead-letter topic and is counted.
- FR-5 In-app SSE toasts keep working unchanged (they stay on the fast path, not behind the queue).
- FR-6 Prometheus alert rules fire when the read model is out of sync: outbox backlog, projection lag p95, dead letters.

## Success criteria
- SC-1 With a gateway that always fails, matching latency (`alert.latency`) is unchanged and `notifications.dead` increases.
- SC-2 Redelivering the same alert delivers once (`notifications.duplicate` increases).
- SC-3 `promtool check rules` passes; rules are loaded by the compose Prometheus.

## Out of scope
Real email/push provider and consent flow (T17), splitting matching/ingest into separate deployables (scale path),
legacy-app anti-corruption layer (needs the legacy schema).

## Assumptions
Pub/Sub stays the transport (maps 1:1 to SQS). Dead-letter policy support in floci is unverified.
