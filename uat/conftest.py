"""UAT fixtures. Tests run against a live stack (docker compose up) and only use the public HTTP API."""
import os
import time
import uuid

import pytest
import requests

BASE_URL = os.environ.get("BASE_URL", "http://localhost:8080")
RAV4_QUERY = "used Toyota RAV4 under $15,000 with under 120,000 km near Toronto"
PET_QUERY = "2 bedroom pet friendly apartment near Toronto under $2,800"


@pytest.fixture(scope="session", autouse=True)
def stack_is_up():
    deadline = time.time() + 120
    while time.time() < deadline:
        try:
            if requests.get(f"{BASE_URL}/health", timeout=2).json().get("status") == "UP":
                return
        except requests.RequestException:
            pass
        time.sleep(2)
    pytest.exit(f"stack not healthy at {BASE_URL}", returncode=2)


class Api:
    """Thin client. Every test gets its own user so saved searches and alerts never collide."""

    def __init__(self, user):
        self.user = user

    def _get(self, path, timeout=15, **params):
        r = requests.get(f"{BASE_URL}{path}", params={"user": self.user, **params}, timeout=timeout)
        r.raise_for_status()
        return r.json()

    def search(self, q, ranker="V3", k=100):
        return self._get("/api/search", q=q, ranker=ranker, k=k)

    def save(self, q, ranker="V3"):
        r = requests.post(f"{BASE_URL}/api/saved", params={"user": self.user}, json={"q": q, "ranker": ranker}, timeout=15)
        r.raise_for_status()
        return r.json()

    def saved(self):
        return self._get("/api/saved")

    def delete_saved(self, saved_id):
        r = requests.delete(f"{BASE_URL}/api/saved/{saved_id}", params={"user": self.user}, timeout=15)
        return r.status_code

    def alerts(self):
        return self._get("/api/alerts")

    def post_ad(self, **ad):
        r = requests.post(f"{BASE_URL}/api/listings", json=ad, timeout=15)
        r.raise_for_status()
        return r.json()["id"]

    def eval(self):
        return self._get("/api/eval", timeout=90)  # runs 15 searches; slow on a cold JVM

    def compare(self, q, a, b):
        return self._get("/api/compare", q=q, a=a, b=b, k=50)

    def alert_for(self, listing_id, timeout=15):
        """Poll until an alert for this exact listing exists; None if none shows up in time."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            for a in self.alerts():
                if a["listing"]["id"] == listing_id:
                    return a
            time.sleep(0.5)
        return None


def metric(name):
    """Sum of every series of a Prometheus counter or gauge on /metrics; 0.0 when it does not exist yet."""
    total = 0.0
    for line in requests.get(f"{BASE_URL}/metrics", timeout=10).text.splitlines():
        if line.startswith(name) and not line.startswith("#"):
            head, _, value = line.rpartition(" ")
            if head == name or head.startswith(name + "{"):
                total += float(value)
    return total


def wait_for(predicate, timeout=15, step=0.5):
    """Poll until predicate() is truthy; returns its last value."""
    deadline = time.time() + timeout
    value = predicate()
    while not value and time.time() < deadline:
        time.sleep(step)
        value = predicate()
    return value


@pytest.fixture
def api():
    return Api(user=f"uat-{uuid.uuid4().hex[:8]}")


def rav4_ad(**overrides):
    """A listing that satisfies the RAV4 acceptance criteria unless overridden."""
    ad = {
        "category": "AUTOS", "title": "2017 Toyota RAV4 XLE AWD", "price": 14500, "km": 90000, "city": "Toronto",
        "description": f"One owner, safety certified. UAT {uuid.uuid4().hex[:6]}",
        "attrs": {"make": "Toyota", "model": "RAV4", "body": "SUV", "year": "2017"},
    }
    ad.update(overrides)
    return ad


def rental_ad(**overrides):
    """A 2-bedroom Toronto rental under $2,800 that says pets are welcome, unless overridden."""
    ad = {
        "category": "RENTALS", "title": f"Bright 2 bedroom apartment {uuid.uuid4().hex[:6]}", "price": 2500, "city": "Toronto",
        "description": "Spacious two bedroom. Cats and small dogs welcome.",
        "attrs": {"bedrooms": "2", "pets": "yes"},
    }
    ad.update(overrides)
    return ad
