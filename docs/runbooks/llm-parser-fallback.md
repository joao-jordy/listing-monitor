# Runbook: LLM parser falling back to rules

**Trigger**: `query_parse_llm_total` shows `result` values other than `ok`, saved searches are not getting their smarter
criteria, or the app log shows `<provider> parse fallback:` lines.

## Symptom and impact
Saved searches are enriched by an LLM once, in the background. When a call fails, the parser falls back to the rule
parser. Users are not blocked and nothing breaks; saved searches are just less smart. The search path never calls an LLM.

## Diagnose
1. Which provider and why? **(verified metric name)**
   ```bash
   curl -s localhost:8080/metrics | grep '^query_parse_llm_total'
   docker compose logs --tail 200 app | grep "parse fallback"
   ```
   `result` is `ok`, `fallback` (call or validation failed) or `budget` (daily cap reached).
2. Common causes by the exception named in the log line:
   - `HTTP 429`: provider rate limit or quota. Wait, lower traffic, or raise the quota.
   - `ConnectException` or a timeout: network or provider outage. The HTTP timeout is 60 s, so a slow provider delays the
     background enrichment of that saved search.
   - `IllegalArgumentException` (for example `unknown city`, `maxPrice out of range`, `keywords missing`) or a JSON parse error:
     the model answered, but the answer failed validation. This is the safety net working.
3. Is a provider even enabled? `docker compose logs app | grep "query parser:"` shows the active chain. Compose currently
   blanks `ANTHROPIC_API_KEY`, so only Gemini can run until that is restored. Order is Gemini then Claude then rules; set
   `GEMINI_PRIMARY=false` to flip.
4. Budget: `PARSER_DAILY_BUDGET` (default 1000 calls per provider per day) resets at local midnight.

## Fix
- Bad or missing key: set it in `.env` and recreate the app (`docker compose up -d --force-recreate app`). Never paste keys
  into the repository.
- Provider incident: do nothing; rules keep working. To stop spending retries on a dead provider, set `PARSER=rules`.
- Budget exhausted: raise `PARSER_DAILY_BUDGET` or wait for the reset.
- Wrong model id: set `GEMINI_MODEL` or `CLAUDE_MODEL`.

## Verify
New saved searches increment `result="ok"` for the expected provider.

## Follow-up
Task T15d (compare parsers on the golden queries for accuracy, latency and cost) needs a Claude key and decides the default order.
