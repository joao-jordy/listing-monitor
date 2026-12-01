#!/usr/bin/env python3
"""Generates the Grafana dashboards (provisioned from ops/grafana/dashboards). Edit here, re-run, commit the JSON.
   python3 ops/grafana/gen_dashboards.py"""
import json, os

DS = {"type": "prometheus", "uid": "prom"}
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "dashboards")
_id = [0]

def nid():
    _id[0] += 1
    return _id[0]

def tgt(expr, legend="", ref="A"):
    return {"refId": ref, "expr": expr, "legendFormat": legend, "datasource": DS}

def targets(items):
    return [tgt(e, l, chr(65 + i)) for i, (e, l) in enumerate(items)]

def row(title, y):
    return {"id": nid(), "type": "row", "title": title, "collapsed": False, "gridPos": {"x": 0, "y": y, "w": 24, "h": 1}, "panels": []}

def ts(title, items, x, y, w=8, h=7, unit="short", desc="", stack=False, minv=None):
    custom = {"lineWidth": 2, "fillOpacity": 18 if stack else 8, "showPoints": "never"}
    if stack: custom["stacking"] = {"mode": "normal", "group": "A"}
    d = {"unit": unit, "custom": custom}
    if minv is not None: d["min"] = minv
    return {"id": nid(), "type": "timeseries", "title": title, "description": desc, "datasource": DS,
            "gridPos": {"x": x, "y": y, "w": w, "h": h}, "fieldConfig": {"defaults": d, "overrides": []},
            "options": {"legend": {"displayMode": "list", "placement": "bottom"}, "tooltip": {"mode": "multi"}},
            "targets": targets(items)}

def stat(title, expr, x, y, w=4, h=4, unit="short", steps=None, desc="", decimals=None):
    steps = steps or [{"color": "green", "value": None}]
    d = {"unit": unit, "thresholds": {"mode": "absolute", "steps": steps}, "color": {"mode": "thresholds"}}
    if decimals is not None: d["decimals"] = decimals
    return {"id": nid(), "type": "stat", "title": title, "description": desc, "datasource": DS,
            "gridPos": {"x": x, "y": y, "w": w, "h": h}, "fieldConfig": {"defaults": d, "overrides": []},
            "options": {"reduceOptions": {"calcs": ["lastNotNull"]}, "colorMode": "background", "graphMode": "area"},
            "targets": [tgt(expr)]}

def heat(title, expr, x, y, w=12, h=8, desc=""):
    return {"id": nid(), "type": "heatmap", "title": title, "description": desc, "datasource": DS,
            "gridPos": {"x": x, "y": y, "w": w, "h": h},
            "options": {"calculate": False, "color": {"scheme": "Spectral", "mode": "scheme"}, "yAxis": {"unit": "s"}},
            "fieldConfig": {"defaults": {}, "overrides": []},
            "targets": [dict(tgt(expr, "{{le}}"), format="heatmap")]}

def text(title, md, x, y, w=24, h=3):
    return {"id": nid(), "type": "text", "title": title, "gridPos": {"x": x, "y": y, "w": w, "h": h},
            "options": {"mode": "markdown", "content": md}}

def q95(metric, by="le", extra="", window="1m"):
    return f"histogram_quantile(0.95, sum by ({by}) (rate({metric}_bucket{extra}[{window}])))"

def q50(metric, by="le", extra="", window="1m"):
    return f"histogram_quantile(0.5, sum by ({by}) (rate({metric}_bucket{extra}[{window}])))"

LINKS = [{"title": t, "type": "link", "url": u, "icon": "dashboard", "targetBlank": False}
         for t, u in [("Overview", "/d/lm-overview"), ("Pipeline (CQRS)", "/d/lm-pipeline"),
                      ("Search and ranking", "/d/lm-ranking"), ("Runtime (JVM)", "/d/lm-runtime")]]

def dash(uid, title, panels, variables=None, desc=""):
    return {"uid": uid, "title": title, "description": desc, "tags": ["listing-monitor"], "schemaVersion": 39, "version": 1,
            "refresh": "5s", "time": {"from": "now-15m", "to": "now"}, "timezone": "browser", "links": LINKS,
            "templating": {"list": variables or []}, "panels": panels, "editable": True,
            "annotations": {"list": []}}

def save(d):
    json.dump(d, open(os.path.join(OUT, d["uid"] + ".json"), "w"), indent=1)

RANKER = {"name": "ranker", "label": "Ranker", "type": "query", "datasource": DS, "multi": True, "includeAll": True,
          "allValue": ".*", "current": {"text": "All", "value": "$__all"}, "refresh": 2,
          "query": {"query": "label_values(alerts_sent_total, ranker)", "refId": "r"}}

# ============================ 1. OVERVIEW: is the product working? ============================
p = []; y = 0
p.append(text("What this shows", "**Is the alerting product healthy?** Green = within target. SLO: p95 **post-to-alert under 60 s**. "
              "Drill into *Pipeline* (CQRS flow), *Search and ranking* (relevance, LLM, caches) and *Runtime* (JVM).", 0, y, 24, 2)); y += 2
SLO = [{"color": "green", "value": None}, {"color": "orange", "value": 20}, {"color": "red", "value": 60}]
p.append(stat("Alert latency p95 (SLO < 60 s)", q95("alert_latency_seconds", "le", "", "5m"), 0, y, 4, 4, "s", SLO, "Time from listing posted to alert created.", 2))
p.append(stat("Alerts / min", "sum(rate(alerts_sent_total[1m]))*60", 4, y, 4, 4, "short", None, "", 1))
p.append(stat("Listings ingested / min", "sum(rate(listings_ingested_total[1m]))*60", 8, y, 4, 4, "short", None, "", 1))
p.append(stat("HTTP 5xx / min", 'sum(rate(http_server_requests_seconds_count{status="5xx"}[1m]))*60 or vector(0)', 12, y, 4, 4, "short",
              [{"color": "green", "value": None}, {"color": "red", "value": 1}]))
p.append(stat("Match errors (15 m)", "sum(increase(match_errors_total[15m])) or vector(0)", 16, y, 4, 4, "short",
              [{"color": "green", "value": None}, {"color": "red", "value": 1}]))
p.append(stat("Outbox backlog", "outbox_pending", 20, y, 4, 4, "short",
              [{"color": "green", "value": None}, {"color": "orange", "value": 50}, {"color": "red", "value": 500}], "Events written but not yet published.")); y += 4
p.append(ts("Post-to-alert latency", [(q50("alert_latency_seconds", "le,ranker"), "p50 {{ranker}}"), (q95("alert_latency_seconds", "le,ranker"), "p95 {{ranker}}")],
            0, y, 12, 8, "s", "Seconds between a listing being posted and its alert. Includes catalog write, outbox, Pub/Sub, projection and matching.")); 
p.append(ts("Throughput", [("sum(rate(listings_ingested_total[1m]))*60", "listings ingested / min"),
                           ("sum(rate(alerts_sent_total[1m]))*60", "alerts sent / min"),
                           ("sum(rate(savedqueries_created_total[1m]))*60 or vector(0)", "searches saved / min")], 12, y, 12, 8)); y += 8
p.append(ts("HTTP requests by route", [("sum by (route) (rate(http_server_requests_seconds_count[1m]))", "{{route}}")], 0, y, 8, 7, "reqps"))
p.append(ts("HTTP latency p95 by route", [(q95("http_server_requests_seconds", "le,route"), "{{route}}")], 8, y, 8, 7, "s"))
p.append(ts("Saved searches, index, open alert streams", [("savedqueries_active", "active saved searches"), ("index_size", "listings in index"),
                                                         ("sse_streams_open", "open SSE streams")], 16, y, 8, 7))
save(dash("lm-overview", "Listing Monitor: Overview", p, desc="Product health and SLO at a glance."))

# ============================ 2. PIPELINE: CQRS flow ============================
_id[0] = 0; p = []; y = 0
p.append(text("CQRS flow", "`submit` writes the listing and an outbox row to Postgres in one transaction, the **outbox relay** publishes to Pub/Sub, "
              "the **projection** indexes it (read model) and the **matcher** raises alerts. Read side is eventually consistent: watch **projection lag** and **outbox backlog**.", 0, y, 24, 2)); y += 2
p.append(stat("Outbox backlog", "outbox_pending", 0, y, 4, 4, "short", [{"color": "green", "value": None}, {"color": "orange", "value": 50}, {"color": "red", "value": 500}]))
p.append(stat("Projection lag p95", q95("projection_lag_seconds", "le", "", "5m"), 4, y, 4, 4, "s",
              [{"color": "green", "value": None}, {"color": "orange", "value": 5}, {"color": "red", "value": 30}], "Listing posted to indexed (read model updated).", 2))
p.append(stat("Submit to ingest gap (1 m)", "sum(increase(listings_submitted_total[1m])) - sum(increase(listings_ingested_total[1m]))", 8, y, 4, 4, "short",
              [{"color": "green", "value": None}, {"color": "orange", "value": 5}, {"color": "red", "value": 50}], "Written but not yet projected. Stays near 0 when healthy."))
p.append(stat("Match errors (15 m)", "sum(increase(match_errors_total[15m])) or vector(0)", 12, y, 4, 4, "short", [{"color": "green", "value": None}, {"color": "red", "value": 1}]))
p.append(stat("Handle time p95 / listing", q95("listing_handle_duration_seconds", "le", "", "5m"), 16, y, 4, 4, "s", None, "Index + fan-out to all saved searches.", 3))
p.append(stat("Active saved searches", "savedqueries_active", 20, y, 4, 4)); y += 4
p.append(ts("Write side to read side", [("sum(rate(listings_submitted_total[1m]))*60", "submitted (command) / min"),
                                         ("sum(rate(listings_ingested_total[1m]))*60", "ingested (projection) / min"),
                                         ("sum(rate(alerts_sent_total[1m]))*60", "alerts / min")], 0, y, 12, 8,
            desc="The two lines for submitted and ingested should overlap. A gap means the pipeline is lagging."))
p.append(heat("Projection lag distribution", "sum by (le) (increase(projection_lag_seconds_bucket[30s]))", 12, y, 12, 8,
              "Each column is a time slice, color is how many listings landed in that latency bucket.")); y += 8
p.append(ts("Outbox backlog over time", [("outbox_pending", "pending events")], 0, y, 8, 7, desc="Growing backlog means the relay or Pub/Sub is stuck."))
p.append(ts("Ingested by category", [("sum by (category) (rate(listings_ingested_total[1m]))*60", "{{category}}")], 8, y, 8, 7, stack=True))
p.append(ts("Listing handle time (p50 / p95)", [(q50("listing_handle_duration_seconds"), "p50"), (q95("listing_handle_duration_seconds"), "p95")], 16, y, 8, 7, "s")); y += 7
p.append(ts("Match time per saved search (p95)", [(q95("match_duration_seconds", "le,ranker"), "{{ranker}}")], 0, y, 12, 7, "s",
            desc="Lucene candidate lookup for one listing against one saved search."))
p.append(ts("Alerts by ranker", [("sum by (ranker) (rate(alerts_sent_total[1m]))*60", "{{ranker}}")], 12, y, 12, 7, stack=True))
save(dash("lm-pipeline", "Listing Monitor: Pipeline (CQRS)", p, desc="Command side to event stream to projection to alerts."))

# ============================ 3. SEARCH AND RANKING ============================
_id[0] = 0; p = []; y = 0
p.append(text("Relevance and cost", "How searches and matches behave per **ranker version** (V1 keyword baseline, V2 + term graph, V3 semantic), how often caches help, "
              "and how the **LLM query parser** (Claude, then Gemini, then rules) performs. Offline quality (precision, recall, nDCG) is on the app's *Ranking eval* screen.", 0, y, 24, 2)); y += 2
p.append(stat("Search cache hit ratio", "cache_search_hits/(cache_search_hits+cache_search_misses)", 0, y, 4, 4, "percentunit"))
p.append(stat("Parse cache hit ratio", "cache_parse_hits/(cache_parse_hits+cache_parse_misses)", 4, y, 4, 4, "percentunit"))
p.append(stat("Term graph nodes", "termgraph_nodes", 8, y, 4, 4, "short", None, "Terms learned from listings and saved searches."))
p.append(stat("Listings indexed", "index_size", 12, y, 4, 4))
p.append(stat("LLM parse success", 'sum(increase(query_parse_llm_total{result="ok"}[1h])) / clamp_min(sum(increase(query_parse_llm_total[1h])), 1)', 16, y, 4, 4, "percentunit",
              [{"color": "red", "value": None}, {"color": "orange", "value": 0.8}, {"color": "green", "value": 0.95}], "Share of LLM parses accepted (rest fell back). Empty when no LLM key is set."))
p.append(stat("Rule parser fallbacks (1 h)", 'sum(increase(query_parse_llm_total{result="fallback"}[1h])) or vector(0)', 20, y, 4, 4, "short")); y += 4
p.append(ts("Search latency by ranker (p50 / p95)", [(q50("search_duration_seconds", "le,ranker", '{ranker=~"$ranker"}'), "p50 {{ranker}}"),
                                                    (q95("search_duration_seconds", "le,ranker", '{ranker=~"$ranker"}'), "p95 {{ranker}}")], 0, y, 12, 8, "s"))
p.append(ts("Alert volume by ranker", [('sum by (ranker) (rate(alerts_sent_total{ranker=~"$ranker"}[1m]))*60', "{{ranker}} alerts / min")], 12, y, 12, 8,
            desc="Volume matters as much as accuracy: a ranker that alerts far more often is likely noisier.")); y += 8
p.append(ts("Cache hits and misses", [("rate(cache_search_hits[1m])", "search hits / s"), ("rate(cache_search_misses[1m])", "search misses / s"),
                                       ("rate(cache_parse_hits[1m])", "parse hits / s"), ("rate(cache_parse_misses[1m])", "parse misses / s")], 0, y, 8, 7, "ops"))
p.append(ts("LLM parser outcomes", [("sum by (provider, result) (rate(query_parse_llm_total[5m]))*60", "{{provider}} {{result}} / min")], 8, y, 8, 7,
            desc="ok = model answer accepted, fallback = validation or call failed, budget = daily cap reached."))
p.append(ts("Query parse time", [(q50("query_parse_duration_seconds"), "p50"), (q95("query_parse_duration_seconds"), "p95")], 16, y, 8, 7, "s",
            desc="Parse happens once per distinct text (cached). LLM parsing shows up here as higher latency.")); y += 7
p.append(ts("Match time per saved search (p95) by ranker", [(q95("match_duration_seconds", "le,ranker", '{ranker=~"$ranker"}'), "{{ranker}}")], 0, y, 12, 7, "s"))
p.append(ts("Searches saved per minute", [("sum(rate(savedqueries_created_total[1m]))*60 or vector(0)", "saved / min")], 12, y, 12, 7))
save(dash("lm-ranking", "Listing Monitor: Search and ranking", p, [RANKER], "Relevance, caches and the LLM parser."))

# ============================ 4. RUNTIME ============================
_id[0] = 0; p = []; y = 0
p.append(text("Runtime", "JVM health for the Java 25 service. Fan-out runs on **virtual threads**, so platform thread count should stay flat while load grows.", 0, y, 24, 2)); y += 2
p.append(stat("Uptime", "process_uptime_seconds", 0, y, 4, 4, "s"))
p.append(stat("Heap used", 'sum(jvm_memory_used_bytes{area="heap"})', 4, y, 4, 4, "bytes"))
p.append(stat("Heap used / max", 'sum(jvm_memory_used_bytes{area="heap"}) / sum(jvm_memory_max_bytes{area="heap"})', 8, y, 4, 4, "percentunit",
              [{"color": "green", "value": None}, {"color": "orange", "value": 0.75}, {"color": "red", "value": 0.9}]))
p.append(stat("Process CPU", "process_cpu_usage", 12, y, 4, 4, "percentunit"))
p.append(stat("Live threads", "jvm_threads_live_threads", 16, y, 4, 4))
p.append(stat("Open file descriptors", "process_files_open_files", 20, y, 4, 4)); y += 4
p.append(ts("Heap by pool", [('sum by (id) (jvm_memory_used_bytes{area="heap"})', "{{id}}")], 0, y, 12, 8, "bytes", stack=True))
p.append(ts("GC pauses", [("sum(rate(jvm_gc_pause_seconds_sum[1m]))", "time paused / s"), ("sum(rate(jvm_gc_pause_seconds_count[1m]))", "pauses / s")], 12, y, 12, 8)); y += 8
p.append(ts("CPU", [("process_cpu_usage", "process"), ("system_cpu_usage", "system")], 0, y, 8, 7, "percentunit", minv=0))
p.append(ts("Threads", [("jvm_threads_live_threads", "live"), ("jvm_threads_peak_threads", "peak"), ("jvm_threads_daemon_threads", "daemon")], 8, y, 8, 7))
p.append(ts("Non-heap memory", [('sum by (id) (jvm_memory_used_bytes{area="nonheap"})', "{{id}}")], 16, y, 8, 7, "bytes", stack=True))
save(dash("lm-runtime", "Listing Monitor: Runtime (JVM)", p, desc="JVM memory, GC, CPU, threads."))
print("dashboards written:", sorted(os.listdir(OUT)))
