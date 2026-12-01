# ADR 0001: Hexagonal architecture on Java 25 with virtual threads
**Decision**: ports and adapters; core packages import only the JDK. Java 25 (no preview features), virtual threads for HTTP and match fan-out.
**Why**: swap emulated GCP for real GCP, or an LLM parser for rules, without touching domain code; small agent tasks with checkable boundaries.
**Consequence**: an architecture test fails the build on a violation.
