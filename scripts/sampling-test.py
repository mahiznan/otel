#!/usr/bin/env python3
"""
Sampling verification harness.

Sends N requests per scenario through the gateway, waits for the agents to flush,
then asks Jaeger which traces actually arrived and reports, per scenario:
  sent      requests sent
  kept      traces found in Jaeger (a trace with a gateway span)
  kept %    kept / sent  -> compare to the sampler ratio you configured
  complete  kept traces that contain every expected service (gateway/A/B)
  partial   kept traces missing an expected service  -> broken propagation/sampling mismatch
and the number of orphan traces (traces with NO gateway span, i.e. a downstream
service sampled on its own) -> the signature of sampler misconfiguration.

Usage: sampling-test.py [N=20] [--gateway URL] [--jaeger URL]
"""
import argparse, collections, json, time, urllib.request, urllib.error, datetime as dt

SCENARIOS = [  # name, path, expected services, is_error
    ("fast",         "/a/fast",         {"gateway", "service-a"}, False),
    ("call-b",       "/a/call-b",       {"gateway", "service-a", "service-b"}, False),
    ("order",        "/a/order/42",     {"gateway", "service-a", "service-b"}, False),
    ("slow(1.1s)",   "/a/slow?ms=1100", {"gateway", "service-a"}, False),   # kept by a latency policy, not by error
    ("error",        "/a/error",        {"gateway", "service-a"}, True),
    ("boom",         "/a/boom",         {"gateway", "service-a"}, True),
    ("call-b-fail",  "/a/call-b-fail",  {"gateway", "service-a", "service-b"}, True),
    ("call-b-boom",  "/a/call-b-boom",  {"gateway", "service-a", "service-b"}, True),
]

def get(url):
    try:
        with urllib.request.urlopen(url, timeout=30) as r: return r.status, r.read().decode()
    except urllib.error.HTTPError as e: return e.code, e.read().decode()

def val(v): return next(iter(v.values()))

def fetch_traces(jaeger, start, end):
    """merge spans of all traces seen from any of our three services"""
    traces = collections.defaultdict(list)   # traceId -> [(service, name, attrs)]
    for svc in ("gateway", "service-a", "service-b"):
        q = (f"{jaeger}/api/v3/traces?query.service_name={svc}"
             f"&query.start_time_min={start}&query.start_time_max={end}&query.search_depth=1500")
        code, body = get(q)
        if code != 200: raise SystemExit(f"Jaeger query failed {code}: {body[:200]}")
        for line in body.splitlines():
            if not line.strip(): continue
            for rs in json.loads(line)["result"]["resourceSpans"]:
                name = [a["value"]["stringValue"] for a in rs["resource"]["attributes"] if a["key"] == "service.name"][0]
                for ss in rs["scopeSpans"]:
                    for s in ss["spans"]:
                        attrs = {a["key"]: val(a["value"]) for a in s.get("attributes", [])}
                        traces[s["traceId"]].append((name, s["name"], attrs, s["spanId"]))
    for t in traces:  # de-dup spans seen via several queries
        traces[t] = list({sp[3]: sp for sp in traces[t]}.values())
    return traces

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("n", nargs="?", type=int, default=20)
    ap.add_argument("--gateway", default="http://gateway-my-project.apps-crc.testing")
    ap.add_argument("--wait", type=int, default=25, help="seconds to wait before querying (agent batch 5s + collector tail decision_wait 10s)")
    ap.add_argument("--jaeger", default="http://jaeger-my-project.apps-crc.testing")
    a = ap.parse_args()
    fmt = "%Y-%m-%dT%H:%M:%SZ"
    start = (dt.datetime.now(dt.UTC) - dt.timedelta(seconds=5)).strftime(fmt)

    print(f"sending {a.n} requests x {len(SCENARIOS)} scenarios ...")
    codes = collections.defaultdict(collections.Counter)
    for i in range(a.n):
        for name, path, _, _ in SCENARIOS:
            codes[name][get(a.gateway + path)[0]] += 1
    print(f"waiting {a.wait}s for agents/collector to flush ...")
    time.sleep(a.wait)
    end = (dt.datetime.now(dt.UTC) + dt.timedelta(seconds=30)).strftime(fmt)
    traces = fetch_traces(a.jaeger, start, end)

    paths = {p.split("?")[0]: n for n, p, _, _ in SCENARIOS}
    kept, complete, partial = (collections.Counter() for _ in range(3))
    orphans = collections.Counter()
    for tid, spans in traces.items():
        services = {s[0] for s in spans}
        gw = [s for s in spans if s[0] == "gateway" and s[2].get("url.path") in paths]
        if not gw:
            orphans["+".join(sorted(services))] += 1
            continue
        name = paths[gw[0][2]["url.path"]]
        kept[name] += 1
        exp = next(e for n, _, e, _ in SCENARIOS if n == name)
        (complete if exp <= services else partial)[name] += 1

    print(f"\n{'scenario':<13}{'type':<7}{'sent':>5}{'kept':>6}{'kept %':>8}{'complete':>10}{'partial':>9}   http codes")
    tot = collections.Counter()
    for name, _, _, err in SCENARIOS:
        k, kind = kept[name], "ERROR" if err else "ok"
        print(f"{name:<13}{kind:<7}{a.n:>5}{k:>6}{100*k/a.n:>7.0f}%{complete[name]:>10}{partial[name]:>9}   {dict(codes[name])}")
        tot[kind + "_sent"] += a.n; tot[kind + "_kept"] += k
    for kind in ("ok", "ERROR"):
        s, k = tot[kind + "_sent"], tot[kind + "_kept"]
        print(f"  all {kind:<5} traces: kept {k}/{s} = {100*k/s:.0f}%")
    print("\norphan traces (no gateway span):", dict(orphans) or "none")
    if tot["ERROR_kept"] < tot["ERROR_sent"]:
        print(f"!! {tot['ERROR_sent']-tot['ERROR_kept']} error traces were NOT recorded "
              "(expected when sampling < 100% for errors)")

if __name__ == "__main__": main()
