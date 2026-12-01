---
name: hexagonal-change
description: Add or change a port or adapter without breaking the hexagonal rules. Use when introducing a new external dependency (database, queue, API, LLM) or a new inbound channel.
---

# Adding a port or adapter

1. Need a new capability from the outside world? Add a small interface to `port/Ports.java`, in the language of the domain (not the vendor).
2. Implement it in `adapter/<name>/`. Vendor types (Lucene, GCP, Jackson) never cross the port; map to domain records at the boundary.
3. Wire it in `Main` behind an env switch with a safe default (memory or rules), so tests and CI need no cloud.
4. Cover it: a unit test with the in-memory adapter, and an e2e check in `scripts/smoke.sh` if it changes the flow.
5. Run `MonitorTests.coreDoesNotDependOnAdapters`. If it fails, you leaked a type; fix the port, not the test.
6. Examples to copy: `adapter/gcp/GcpAdapters.java` (Pub/Sub, Firestore), `adapter/parse/RuleQueryParser.java`.
