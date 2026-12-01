---
name: sdlc-flow
description: How a change moves from idea to production in this repo (spec-kit, tests, CI gates, canary). Use when starting a feature, opening a PR, or asking "what is the process here".
---

# SDLC flow

1. **Frame**: one-page problem and metric. `/speckit-specify` writes `specs/NNN-name/spec.md`. Ambiguity: `/speckit-clarify`.
2. **Plan**: `/speckit-plan` then `/speckit-tasks`. Check the plan against the constitution (hexagonal, evidence, observability).
3. **Build**: `/speckit-implement`, one task per commit, test first. Agents work from `tasks.md` only.
4. **Verify locally**: `mvn verify` (Java 25 container if needed) and `./scripts/smoke.sh` against `docker compose up`.
5. **PR**: description = what, why, spec link, before/after ranking numbers if ranking changed, dashboard screenshot if a flow was added.
6. **CI** blocks on: build and tests, architecture test, ranking gate, Trivy, compose e2e. Claude review comments are advisory except constitution violations.
7. **CD** (manual trigger today, never run yet): require green CI, deploy staging, smoke test, manual approval, 10% canary, metric check, promote or roll back.
8. **Learn**: update the spec's success criteria with measured results; write an ADR for any decision someone will ask about later.

Agent tips: keep context small, link files instead of pasting, ask for the failing test before the fix, and stop to ask when the spec is silent.
