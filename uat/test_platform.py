"""
UAT: platform behavior around the use cases: health, notification pipeline, observability, input errors, UI.

These check what an operator or an API client sees, using only the public HTTP surface.
"""
import pytest
import requests

from conftest import BASE_URL, RAV4_QUERY, metric, rav4_ad, wait_for

pytestmark = pytest.mark.uat


# ---- health and the UI -----------------------------------------------------------------------------------------

def test_health_reports_up_with_a_populated_index():
    body = requests.get(f"{BASE_URL}/health", timeout=10).json()
    assert body["status"] == "UP"
    assert body["listings"] > 0


def test_web_ui_is_served():
    r = requests.get(f"{BASE_URL}/", timeout=10)
    assert r.status_code == 200
    assert r.headers["content-type"].startswith("text/html")
    assert "Listing Monitor" in r.text


# ---- API surface -----------------------------------------------------------------------------------------------

def test_rankers_are_listed_with_the_baseline_first():
    ids = [r["id"] for r in requests.get(f"{BASE_URL}/api/rankers", timeout=10).json()]
    assert ids[:3] == ["V1", "V2", "V3"]


def test_parse_endpoint_agrees_with_search(api):
    """The chips the UI shows (parse) must equal the criteria search actually used."""
    parsed = requests.get(f"{BASE_URL}/api/parse", params={"q": RAV4_QUERY}, timeout=10).json()
    assert parsed == api.search(RAV4_QUERY)["criteria"]


def test_posting_an_ad_in_an_unknown_city_is_rejected(api):
    r = requests.post(f"{BASE_URL}/api/listings", json=rav4_ad(city="Atlantis"), timeout=10)
    assert r.status_code == 400
    assert "unknown city" in r.json()["error"]


def test_unknown_api_route_is_not_found():
    assert requests.get(f"{BASE_URL}/api/does-not-exist", timeout=10).status_code == 404


def test_simulator_adds_listings_to_the_index():
    """Given the simulator publishes N listings, Then they reach the read model through the event stream."""
    before = requests.get(f"{BASE_URL}/health", timeout=10).json()["listings"]
    r = requests.post(f"{BASE_URL}/api/simulate", params={"n": 5}, timeout=10)
    assert r.status_code == 202 and r.json()["published"] == 5
    assert wait_for(lambda: requests.get(f"{BASE_URL}/health", timeout=10).json()["listings"] >= before + 5)


# ---- notification pipeline and observability -------------------------------------------------------------------

def test_matched_alert_is_published_and_delivered_through_the_notification_queue(api):
    """Given a saved search and a matching ad, Then the alert goes through the queue and the dispatcher delivers it."""
    published, delivered = metric("notifications_published_total"), metric("notifications_delivered_total")
    api.save(RAV4_QUERY)
    assert api.alert_for(api.post_ad(**rav4_ad())) is not None
    assert wait_for(lambda: metric("notifications_published_total") > published), "alert was never published to the queue"
    assert wait_for(lambda: metric("notifications_delivered_total") > delivered), "dispatcher never delivered it"


def test_pipeline_metrics_are_exposed_for_dashboards_and_alarms(api):
    """Every series the Grafana dashboards and Prometheus alert rules rely on exists on /metrics."""
    api.save(RAV4_QUERY)
    api.post_ad(**rav4_ad())
    text = requests.get(f"{BASE_URL}/metrics", timeout=10).text
    for name in ["alerts_sent_total", "listings_ingested_total", "outbox_pending", "projection_lag_seconds_bucket",
                 "notifications_published_total", "index_size"]:
        assert f"\n{name}" in "\n" + text, f"missing metric {name}"


def test_read_model_is_in_sync_with_the_catalog():
    """The condition the sync alarms watch: nothing is stuck in the outbox once the system is idle."""
    assert wait_for(lambda: metric("outbox_pending") == 0, timeout=20), "outbox backlog did not drain"
