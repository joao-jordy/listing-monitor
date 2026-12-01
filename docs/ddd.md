# Domain model (DDD): scopes, language, contexts

Goal: agree on what each part of the problem means and owns before writing tests and code. TDD starts per context, from the
rules below.

## 1. Domain and subdomains

Domain: **buyer-side discovery in an online classifieds marketplace**: help a buyer learn about the right listing before
someone else does.

| Subdomain | Type | Why |
| --- | --- | --- |
| Matching and relevance (decide, rank, explain) | **Core** | Where we beat today's saved searches. Invest, own, test hardest. |
| Search intent (understand natural language) | **Core** (thin) | Turns "pet friendly, near Toronto" into constraints. LLM or rules. |
| Saved searches and alerts | Supporting | Needed for the product, shaped by us. |
| Notification delivery (push, email, SMS, consent) | Supporting | Buy or reuse existing platform; we need a clean seam. |
| Measurement and experimentation | Supporting | Proves value; reusable by other teams. |
| Listing catalog (seller side) | **Upstream, not ours** | Marketplace system of record. We consume its events. |
| Identity and users | Generic | Existing platform. |
| Observability, geo | Generic | Standard tools. |

## 2. Ubiquitous language (use these words in code, tests, tickets)

| Term | Meaning |
| --- | --- |
| Listing | An ad published by a seller; has category, price, location, attributes, description. |
| Search intent | What a buyer means: hard constraints plus soft preferences. Value object, immutable. |
| Constraint (hard filter) | Must hold: category, price range, km, bedrooms, radius. Never ranked, only passed or failed. |
| Keyword / concept | A soft term, expandable through the term graph (pet to cats, dogs). |
| Term graph | Weighted relations between terms learned from listings and saved searches. |
| Ranker (version) | A named, versioned strategy that scores a candidate listing against an intent. |
| Match | Decision that a listing satisfies an intent under a ranker, with a score. |
| Explanation | Human-readable reasons a match was made (or why it was rejected, e.g. negation). |
| Saved search | A user's standing intent plus chosen ranker; can be active or paused. |
| Alert | Immutable fact: "this listing matched this saved search at this time". Unique per (saved search, listing). |
| Delivery | Sending an alert over a channel to a user, subject to consent and throttling. |
| Golden set | Labeled queries with known relevant listings, used for offline evaluation. |
| Projection | Read model built from catalog events; eventually consistent. |

## 3. Bounded contexts

```
 [Listing Catalog] ──ListingPublished/Updated/Removed──▶ [Relevance]  (read model: index + term graph)
   (upstream, SQL)            published language            ▲   │ Match + Explanation
                                                            │   ▼
 [Search Intent] ──SearchIntent (shared kernel)──▶ [Saved Searches & Alerts] ──AlertRaised──▶ [Notification Delivery]
                                                            │                                        │
                                                            └──────── events ───────▶ [Measurement & Experimentation] ◀── delivery/outcome events
 [Identity] ──UserId──▶ (conformist) all contexts
```

| Context | Owns | Aggregates and key types | Invariants | Events (out) |
| --- | --- | --- | --- | --- |
| **Listing Catalog** (upstream) | Listing truth, publish, edit, remove | Listing (root), Seller, Category | Price positive; a removed listing never reappears active | ListingPublished, ListingUpdated, ListingRemoved |
| **Search Intent** | Parsing text to intent | SearchIntent (VO), Constraint, Keyword; port QueryParser | Same text gives same intent (cached); LLM output must pass schema validation; fallback to rules | none (pure service) |
| **Relevance** | Index, term graph, rankers, scoring | Ranker (versioned config), TermGraph, ListingIndex (read model), Match/Explanation | Hard filters never ranked; negated intent never matches; V1 baseline is immutable | none (answers queries) |
| **Saved Searches and Alerts** | Standing intents, matching run, alert history | SavedSearch (root), Alert (immutable) | Owner only can change or delete; one alert per (saved search, listing); paused searches never alert | SearchSaved, AlertRaised |
| **Notification Delivery** | Channels, consent, throttling | Delivery, ChannelPreference | No delivery without consent; max N per user per hour; idempotent per alert | AlertDelivered, AlertDismissed, AlertOpened |
| **Measurement and Experimentation** | Eval, holdout, metrics | GoldenQuery, Experiment, Metric | Holdout users never alerted by the treatment; metrics defined once | none |

Relationships
- Catalog to Relevance: **published language** via events (anti-corruption layer maps the catalog schema to our Listing). Eventual consistency is accepted: the index may lag the catalog by seconds.
- Search Intent and Saved Searches: **shared kernel** on `SearchIntent` (today `Criteria`); changes need both owners.
- Saved Searches to Notification: **customer/supplier** through the `AlertRaised` event.
- Identity: **conformist**; we adopt its user id as is.

## 4. Where this sits in the code today

The prototype is a modular monolith organised by hexagonal layers. Mapping, and the target package-by-context layout:

| Context | Today | Target package |
| --- | --- | --- |
| Catalog | `port.ListingCatalog`, `adapter.sql.SqlCatalog`, `adapter.sim.SampleData` | `catalog` |
| Search Intent | `domain.Model.Criteria`, `adapter.parse.RuleQueryParser`, `app.SavedQueryService.parse` | `intent` |
| Relevance | `domain.Ranking`, `domain.TermGraph`, `domain.Text`, `adapter.lucene`, `app.SearchService` | `relevance` |
| Saved Searches and Alerts | `app.SavedQueryService`, `app.MatchService`, `adapter.memory/gcp` repositories | `watch` |
| Notification | `Notifier` port (SSE in `adapter.http.WebServer`), `AlertQueue` and `Gateway` ports, `app.NotificationDispatcher`, `adapter.notify.LogGateway`, queue adapters in `adapter.memory/gcp` | `notify` |
| Measurement | `app.EvalService`, golden set, `adapter.obs` | `measure` |

Each context keeps the hexagonal rule inside it (domain, ports, adapters). Cross-context calls go through the other context's
published interface or events, never its internals. Splitting into packages (then modules, then services) happens when a
second team or a scaling need appears, not before.

## 5. TDD plan by context (first failing tests, Given/When/Then)

Search Intent
- Given "2 bedroom pet friendly apartment near Toronto under $2,800" When parsed Then category RENTALS, minBedrooms 2, maxPrice 2800, city Toronto, keywords [pet, friendly, apartment].
- Given "under $15,000 with under 120,000 km" Then price and km are not confused.
- Given LLM returns invalid JSON When parsing Then rule parser result is used and a fallback counter increments.

Relevance
- Given a listing saying "No pets allowed" When intent is pet friendly Then no match (negation guard).
- Given "Cats and small dogs welcome" Then match with reason "matches 'pet' via 'cat'".
- Given any ranker, Then hard-filter failures are rejected regardless of text score.
- Given the golden set Then V3 F1 and nDCG@10 are not below V1 (gate).

Saved Searches and Alerts
- Given a saved search and a matching listing arrives twice (redelivery) Then exactly one alert.
- Given a paused saved search Then no alert. Given another user's id Then delete is refused.

Notification Delivery
- Given no consent Then nothing is sent. Given 5 alerts in an hour and a limit of 3 Then the rest are batched.

Catalog and projections
- Given a listing written to the catalog Then an outbox event exists in the same transaction (no write without event).
- Given the same event delivered twice Then the index holds one document and alerts are not duplicated.

Measurement
- Given a user in the holdout Then no alert is delivered but the would-have-alerted event is logged for comparison.

Implemented as tests today: parser, negation, golden-set gate, architecture rule, and the dispatcher rules (idempotent per alert, retry then dead-letter, redelivery after failure, concurrent duplicates). Consent, throttling and the rest are the next tasks (see `specs/001-listing-monitor/tasks.md`).

## 6. Open domain questions for the team
- Who owns the category attribute schema (autos, rentals) and how do we get changes?
- Is "sold" or "price drop" a first-class event? Alerts on price drops change the Alert identity rule (listing plus price version).
- Should a saved search belong to a user or to a device session for logged-out users?
