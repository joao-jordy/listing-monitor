"""
UAT: the main use case from the walkthrough doc.

  "used Toyota RAV4 under $15,000 with under 120,000 km near Toronto"

Acceptance criteria (Given/When/Then) are in each test's docstring. Tests use only the public HTTP API.
"""
import json
import math
import queue
import threading

import pytest
import requests

from conftest import BASE_URL, RAV4_QUERY, rav4_ad

pytestmark = pytest.mark.uat

TORONTO = (43.65, -79.38)


def km_between(lat1, lon1, lat2, lon2):
    p1, p2 = math.radians(lat1), math.radians(lat2)
    a = math.sin((p2 - p1) / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(math.radians(lon2 - lon1) / 2) ** 2
    return 6371 * 2 * math.atan2(math.sqrt(a), math.sqrt(1 - a))


# ---- 1. understanding the search ---------------------------------------------------------------------------

def test_search_text_becomes_editable_filters(api):
    """Given the RAV4 search text, When the buyer searches, Then it is parsed into the expected filters and keywords."""
    c = api.search(RAV4_QUERY)["criteria"]
    assert c["category"] == "AUTOS"
    assert c["maxPrice"] == 15000
    assert c["maxKm"] == 120000
    assert c["city"] == "Toronto" and c["radiusKm"] == 50
    assert c["keywords"] == ["toyota", "rav4"]


# ---- 2. results are right ----------------------------------------------------------------------------------

@pytest.mark.parametrize("ranker", ["V1", "V2", "V3"])
def test_every_result_satisfies_the_search(api, ranker):
    """Given the RAV4 search, When results load, Then every hit is a Toyota RAV4 within price, km and distance."""
    res = api.search(RAV4_QUERY, ranker=ranker)
    assert res["total"] > 0, "demo data should contain RAV4s that match"
    for h in res["hits"]:
        l = h["listing"]
        assert "toyota" in l["title"].lower() and "rav4" in l["title"].lower()
        assert l["price"] <= 15000
        assert l["km"] <= 120000
        assert km_between(*TORONTO, l["lat"], l["lon"]) <= 50 + 0.5


def test_results_explain_why_they_matched(api):
    """Then each hit says why it matched (trust), including the keywords and the budget."""
    for h in api.search(RAV4_QUERY)["hits"][:5]:
        reasons = " | ".join(h["reasons"])
        assert "toyota" in reasons and "rav4" in reasons
        assert "within $15000" in reasons


def test_results_are_ranked_best_first(api):
    scores = [h["score"] for h in api.search(RAV4_QUERY)["hits"]]
    assert scores == sorted(scores, reverse=True)


def test_semantic_ranker_finds_all_relevant_rav4s_with_no_false_ones(api):
    """Given the labeled golden set, Then V3 returns every relevant RAV4 (recall 1.0) and no wrong ones (precision 1.0)."""
    metrics = [m for m in api.eval()["metrics"] if m["query"] == RAV4_QUERY and m["ranker"] == "V3"]
    assert len(metrics) == 1
    m = metrics[0]
    assert m["relevantTotal"] > 0
    assert m["recall"] == pytest.approx(1.0)
    assert m["precision"] == pytest.approx(1.0)
    assert m["ndcgAt10"] == pytest.approx(1.0)


def test_better_ranker_does_not_lose_results(api):
    """Before/after: moving from the keyword baseline V1 to V3 must not drop any RAV4 the baseline found."""
    d = api.compare(RAV4_QUERY, "V1", "V3")
    assert d["lost"] == []
    assert d["afterTotal"] >= d["beforeTotal"]


# ---- 3. the alert, the heart of the use case -----------------------------------------------------------------

def test_saving_the_search_then_posting_a_matching_ad_alerts_the_buyer(api):
    """Given a saved RAV4 search, When a matching RAV4 is posted, Then the buyer is alerted fast, with reasons."""
    saved = api.save(RAV4_QUERY)
    assert saved["userId"] == api.user and saved["active"] is True

    listing_id = api.post_ad(**rav4_ad())
    alert = api.alert_for(listing_id)

    assert alert is not None, "no alert within 15 s"
    assert alert["queryId"] == saved["id"]
    assert alert["latencyMs"] < 60_000  # the stated SLO
    reasons = " | ".join(alert["reasons"])
    assert "toyota" in reasons and "rav4" in reasons
    assert "within $15000" in reasons and "within 120000 km" in reasons
    assert alert["listing"]["price"] == 14500


@pytest.mark.parametrize("label,override", [
    ("over budget", {"price": 15001, "title": "2022 Toyota RAV4 Limited"}),
    ("too many km", {"km": 120001}),
    ("wrong model", {"title": "2017 Toyota Corolla LE", "attrs": {"make": "Toyota", "model": "Corolla", "body": "sedan"}}),
    ("too far from Toronto", {"city": "Calgary"}),
])
def test_ads_that_break_a_constraint_do_not_alert(api, label, override):
    """Given a saved RAV4 search, When an ad violates one hard constraint, Then no alert is raised."""
    api.save(RAV4_QUERY)
    matching = api.post_ad(**rav4_ad())          # control: proves alerts work, so silence below means something
    violating = api.post_ad(**rav4_ad(**override))
    assert api.alert_for(matching) is not None, "control ad should alert"
    assert api.alert_for(violating, timeout=3) is None, f"{label}: must not alert"


def test_one_alert_per_matching_listing(api):
    """Then the same listing never alerts the same saved search twice."""
    api.save(RAV4_QUERY)
    listing_id = api.post_ad(**rav4_ad())
    assert api.alert_for(listing_id) is not None
    assert sum(1 for a in api.alerts() if a["listing"]["id"] == listing_id) == 1


def test_alert_arrives_live_over_server_sent_events(api):
    """Given the buyer has the alerts stream open, When a matching ad is posted, Then the alert is pushed live."""
    api.save(RAV4_QUERY)
    events = queue.Queue()

    def listen():
        with requests.get(f"{BASE_URL}/api/stream", params={"user": api.user}, stream=True, timeout=30) as r:
            for line in r.iter_lines(decode_unicode=True):
                if line and line.startswith("data: "):
                    events.put(json.loads(line[6:]))

    threading.Thread(target=listen, daemon=True).start()
    import time
    time.sleep(1.0)  # let the stream subscribe
    listing_id = api.post_ad(**rav4_ad())
    seen = []
    while True:
        try:
            seen.append(events.get(timeout=10)["listing"]["id"])
        except queue.Empty:
            break
        if listing_id in seen:
            break
    assert listing_id in seen, "alert was not pushed over SSE"


# ---- 4. managing saved searches ------------------------------------------------------------------------------

def test_user_manages_own_saved_searches_and_alerts_are_private(api):
    """Then saved searches belong to their owner, can be deleted, and alerts do not leak to other users."""
    mine = api.save(RAV4_QUERY)
    assert [s["id"] for s in api.saved()] == [mine["id"]]

    other = type(api)(user=api.user + "-other")
    assert other.saved() == []
    assert other.delete_saved(mine["id"]) == 404          # cannot delete someone else's search

    listing_id = api.post_ad(**rav4_ad())
    assert api.alert_for(listing_id) is not None
    assert all(a["listing"]["id"] != listing_id for a in other.alerts())

    assert api.delete_saved(mine["id"]) == 200
    assert api.saved() == []
