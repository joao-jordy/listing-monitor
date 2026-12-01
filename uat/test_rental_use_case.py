"""
UAT: the second golden use case, a rental with fuzzy intent and a negation trap.

  "2 bedroom pet friendly apartment near Toronto under $2,800"

Covers what the RAV4 suite cannot: synonyms ("cats and small dogs welcome" means pet friendly), the negation guard
("no pets allowed" must never alert), and the ranker comparison that justifies V3 over the keyword baseline.
"""
import re

import pytest

from conftest import PET_QUERY, rental_ad

pytestmark = pytest.mark.uat

NEGATED = re.compile(r"no pets|not allowed|strictly no", re.IGNORECASE)


# ---- understanding the search ------------------------------------------------------------------------------

def test_pet_search_text_becomes_editable_filters(api):
    """Given the pet-friendly search text, When the buyer searches, Then rental filters and keywords are extracted."""
    c = api.search(PET_QUERY)["criteria"]
    assert c["category"] == "RENTALS"
    assert c["minBedrooms"] == 2
    assert c["maxPrice"] == 2800
    assert c["city"] == "Toronto"
    assert c["keywords"] == ["pet", "friendly", "apartment"]


# ---- results are right -------------------------------------------------------------------------------------

def test_semantic_results_respect_hard_filters_and_never_say_no_pets(api):
    """Given the pet search with V3, Then every hit has 2+ bedrooms, costs at most $2,800 and does not forbid pets."""
    res = api.search(PET_QUERY, ranker="V3")
    assert res["total"] > 0
    for h in res["hits"]:
        l = h["listing"]
        assert l["price"] <= 2800
        assert int(l["attrs"].get("bedrooms", "0")) >= 2
        assert not NEGATED.search(l["description"]), f"negated listing leaked: {l['description']}"


def test_semantic_ranker_recovers_pet_friendly_listings_the_baseline_misses(api):
    """Before/after: V3 finds more of the truly pet-friendly rentals than the keyword baseline V1, and stays precise."""
    by_ranker = {m["ranker"]: m for m in api.eval()["metrics"] if m["query"] == PET_QUERY}
    v1, v3 = by_ranker["V1"], by_ranker["V3"]
    assert v3["recall"] > v1["recall"]
    assert v3["precision"] >= 0.7


def test_semantic_ranker_beats_baseline_on_the_whole_golden_set(api):
    """The CI gate, seen from outside: V3 average F1 is above V1 and nDCG@10 is not below."""
    def avg(ranker, field):
        rows = [m for m in api.eval()["metrics"] if m["ranker"] == ranker]
        values = [(2 * m["precision"] * m["recall"] / (m["precision"] + m["recall"])) if field == "f1" and (m["precision"] + m["recall"]) else
                  m.get(field, 0.0) for m in rows]
        return sum(values) / len(values)

    assert avg("V3", "f1") > avg("V1", "f1")
    assert avg("V3", "ndcgAt10") >= avg("V1", "ndcgAt10") - 1e-9


# ---- alerts: synonyms and negation ---------------------------------------------------------------------------

def test_pet_friendly_synonyms_alert_the_buyer(api):
    """Given a saved pet search, When an ad says "Cats and small dogs welcome", Then the buyer is alerted."""
    saved = api.save(PET_QUERY, ranker="V3")
    alert = api.alert_for(api.post_ad(**rental_ad()))
    assert alert is not None, "synonym match should alert under V3"
    assert alert["queryId"] == saved["id"]
    assert alert["rankerId"].upper() == "V3"


def test_no_pets_ad_never_alerts(api):
    """Given a saved pet search, When an ad says "No pets allowed", Then no alert (negation guard)."""
    api.save(PET_QUERY, ranker="V3")
    control = api.post_ad(**rental_ad())  # proves alerts work, so silence below means something
    negated = api.post_ad(**rental_ad(description="Spacious two bedroom. No pets allowed.", attrs={"bedrooms": "2", "pets": "no"}))
    assert api.alert_for(control) is not None, "control ad should alert"
    assert api.alert_for(negated, timeout=3) is None, "a negated ad must not alert"


@pytest.mark.parametrize("label,override", [
    ("over budget", {"price": 2801}),
    ("too few bedrooms", {"attrs": {"bedrooms": "1", "pets": "yes"}}),
    ("too far from Toronto", {"city": "Calgary"}),
])
def test_rentals_that_break_a_constraint_do_not_alert(api, label, override):
    api.save(PET_QUERY, ranker="V3")
    control = api.post_ad(**rental_ad())
    violating = api.post_ad(**rental_ad(**override))
    assert api.alert_for(control) is not None, "control ad should alert"
    assert api.alert_for(violating, timeout=3) is None, f"{label}: must not alert"


def test_ranker_is_chosen_per_saved_search(api):
    """Given the same synonym ad, Then the keyword baseline V1 stays silent while V3 alerts: the ranker is per search."""
    v1 = api.save(PET_QUERY, ranker="V1")
    v3 = api.save(PET_QUERY, ranker="V3")
    assert v1["rankerId"].upper() == "V1" and v3["rankerId"].upper() == "V3"

    listing_id = api.post_ad(**rental_ad())
    assert api.alert_for(listing_id) is not None
    queries = {a["queryId"] for a in api.alerts() if a["listing"]["id"] == listing_id}
    assert v3["id"] in queries
    assert v1["id"] not in queries, "V1 needs the literal word 'pet' and must not match a synonym-only ad"


def test_two_saved_searches_get_one_alert_each_for_the_same_listing(api):
    """One alert per (saved search, listing): two searches match, each alerts once and never twice."""
    a = api.save(PET_QUERY, ranker="V3")
    b = api.save(PET_QUERY, ranker="V3")
    listing_id = api.post_ad(**rental_ad())
    from conftest import wait_for
    assert wait_for(lambda: len([x for x in api.alerts() if x["listing"]["id"] == listing_id]) >= 2)
    ids = [x["queryId"] for x in api.alerts() if x["listing"]["id"] == listing_id]
    assert sorted(ids) == sorted({a["id"], b["id"]})
