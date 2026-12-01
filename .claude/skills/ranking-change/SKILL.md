---
name: ranking-change
description: Safely change ranking, the term graph, the tokenizer or the query parser, and prove the effect with before/after numbers. Use for any relevance work.
---

# Ranking change protocol

1. Add or adjust a ranker version in `domain/Ranking.java`; never edit V1 (it is the baseline).
2. If the change targets a failure, add a golden query in `adapter/sim/SampleData.golden()` that reproduces it, with ground truth from structured attributes.
3. Run the eval: `mvn -q test` prints precision, recall, nDCG@10 and F1 per query and ranker; or open Compare / Ranking eval in the UI.
4. Rules of thumb learned here: raise recall with expansion, protect precision with coverage and the negation guard, and always report alert volume (hits), not only top-10 quality. Learned graph edges are noisy: never let one keyword be satisfied by another keyword.
5. PR must include the before/after table. CI gate: V3 average nDCG@10 and F1 not below V1.
6. Roll out per saved query via `rankerId`, shadow first, then a holdout experiment (see the walkthrough doc).
