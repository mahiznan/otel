# OpenTelemetry Tracing & Sampling Playground

A small, hands-on lab for learning distributed tracing with the **OpenTelemetry Java agent**,
**head vs. tail sampling**, and the **OpenTelemetry Collector**, running on OpenShift (CRC).

- 1 Spring Cloud Gateway + 2 Spring Boot services, **no Micrometer / Actuator** (pure OTel agent)
- Traces exported over OTLP to an OTel Collector, then to Jaeger
- A test harness that measures exactly which traces survive a given sampling configuration

## Architecture

```
                         ┌────────────┐      ┌────────────┐
 client ──HTTP──> gateway │ service-a  │ ───> │ service-b  │      (Java agent in every JVM)
 (Route)           :8080  │   :8080    │      │   :8080    │
                         └─────┬──────┘      └─────┬──────┘
          all spans (OTLP/HTTP, always_on) ─────────┘
                               │
                               ▼
                     ┌───────────────────┐   keep: errors, traces > 1s, 10% of the rest
                     │  otel-collector   │   (tail_sampling, 1 replica)
                     └─────────┬─────────┘
                               │ OTLP/gRPC
                               ▼
                     ┌───────────────────┐
                     │      Jaeger       │   UI + /api/v3, in-memory storage
                     └───────────────────┘
```

| Component | Version |
|---|---|
| Spring Boot / Spring Cloud | 4.2.0 / 2026.0.0 (Java 21 target) |
| OTel Java agent | 2.34.0 |
| OTel Collector (contrib) | 0.166.0 |
| Jaeger | 2.23.0 |

## Repository layout

```
gateway/ service-a/ service-b/   Maven modules (each has a Dockerfile)
agent/download.sh                Fetches the OTel agent jar (jar itself is git-ignored)
k8s/otel-playground.yaml         Deployments, Services, Route for the 3 apps (+ all OTEL_* env)
k8s/jaeger.yaml                  Jaeger Deployment, Service, Route
k8s/otel-collector.yaml          Collector ConfigMap (tail sampling), Deployment, Service
scripts/sampling-test.py         Sampling verification harness
scripts/set-sampler.sh           Switch a deployment's sampler and wait for rollout
```

## Prerequisites

Java 21+, Maven, Docker, `oc` logged in to a cluster (tested on CRC), Python 3.11+, optionally
[HTTPie](https://httpie.io). The manifests assume the project/namespace **`my-project`**; if you use
another, change the image paths in `k8s/otel-playground.yaml` and the `docker tag` commands below.

## Build, push, deploy

```bash
agent/download.sh                                   # once: fetch the agent jar
mvn -q -DskipTests package                          # build the three jars

REG=default-route-openshift-image-registry.apps-crc.testing
oc whoami -t | docker login -u developer --password-stdin $REG
TAG=5                                               # must match the tag in k8s/otel-playground.yaml
for m in gateway service-a service-b; do            # build from the repo ROOT (Dockerfiles copy agent/)
  docker build -f $m/Dockerfile -t $REG/my-project/$m:$TAG .
  docker push $REG/my-project/$m:$TAG
done

oc apply -f k8s/jaeger.yaml -f k8s/otel-collector.yaml -f k8s/otel-playground.yaml
```

> A node won't re-pull an existing tag (`IfNotPresent`). **Bump the tag** whenever you rebuild an
> image, and update it in `k8s/otel-playground.yaml`.

URLs: `oc get route` (defaults: `http://gateway-my-project.apps-crc.testing`,
`http://jaeger-my-project.apps-crc.testing`).

## Sample APIs (through the gateway: `/a/**` → service-a, `/b/**` → service-b)

| Request | Shows |
|---|---|
| `/a/fast`, `/b/hello`, `/b/compute/7` | simple single-service traces |
| `/a/call-b`, `/a/call-b-twice` | gateway → A → B, one and two downstream calls |
| `/a/slow?ms=1500` | a slow span |
| `/a/error`, `/b/fail`, `/a/call-b-fail` | handled 500s (span marked as error) |
| `/a/boom`, `/b/boom`, `/a/call-b-boom` | unhandled exceptions → `exception` event with stack trace |
| `/a/order/{id}?items=3` | custom `@WithSpan`, span attributes and events, plus a call to B |

```bash
H=http://gateway-my-project.apps-crc.testing
http $H/a/call-b-twice
http $H/a/slow ms==1500
http $H/a/call-b traceparent:00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01   # propagation
```

## Viewing traces and logs

- **Jaeger UI**: pick service `gateway` → Find Traces. Look up a trace by ID with *Lookup by Trace ID*
  or `/trace/<id>`. The trace ID is **not** a tag: it is in the URL / header; span ID is in the span detail.
  (The `jaeger` service in the list is Jaeger tracing itself; ignore it.)
- **Logs carry the trace**: every log line has `trace_id=… span_id=…`, so you can grep a request across services:
  ```bash
  oc logs -f deploy/gateway
  oc logs -f deploy/service-a
  oc logs -f deploy/service-b
  oc logs -f -l 'app in (gateway,service-a,service-b)' --prefix --max-log-requests=5   # all at once
  ```
- Agents also print each span to the console (`OTEL_TRACES_EXPORTER=otlp,logging`); this is **not** sampled.
- Jaeger 2.x API is under `/api/v3` (e.g. `/api/v3/services`), not `/api/services`.

## Sampling: how to verify it

```bash
python3 scripts/sampling-test.py 40      # 40 requests per scenario, then compares with what Jaeger holds
```

The harness reports, per scenario: traces **kept**, **kept %**, **complete** vs **partial** traces, and
**orphan** traces (traces with no gateway span → a downstream service sampled on its own).
Switch samplers with `scripts/set-sampler.sh <deployment> <sampler> [ratio]`; reset everything with
`oc apply -f k8s/otel-playground.yaml`.

### Results observed

| Setup | OK traces kept | ERROR traces kept | Notes |
|---|---|---|---|
| `always_on` everywhere, agents → Jaeger | 100% | 100% | baseline, all traces complete |
| Head: gateway `parentbased_traceidratio 0.25`, services `parentbased_always_on` | ~24% | ~26% | complete traces; **~75% of errors lost** |
| Head misconfig: service-a plain `traceidratio 0.5` | ~27% | ~18% | 72 **orphan** traces (A sampled independently) |
| **Tail**: agents `always_on` → Collector `tail_sampling` | ~7–10% | **100%** | slow (>1s) traces 100% too; all traces complete |

**Key lessons**
1. **Head sampling decides before the outcome is known**, so it cannot guarantee that error traces are kept.
2. Downstream services must use a **parent-based** sampler to follow the gateway's decision; otherwise you get orphan/fragmented traces.
3. **Tail sampling** (Collector) decides after the trace completes, so it can keep 100% of errors and slow traces
   and sample the rest. Requirements: agents must send **everything** (`always_on`); all spans of a trace must reach the
   **same collector instance** (1 replica here; use trace-ID-aware load balancing to scale).
4. Tail sampling costs memory (`num_traces`) and delay (`decision_wait`: traces appear ~10–15 s later).

### Collector policies (`k8s/otel-collector.yaml`)

`keep-errors` (status ERROR) · `keep-slow` (>1000 ms) · `sample-rest` (10%). A trace is kept if **any** policy matches.
Collector decision counters: `oc port-forward deploy/otel-collector 18888:8888`, then
`curl -s localhost:18888/metrics | grep tail_sampling`.

## Agent configuration (all via env in `k8s/otel-playground.yaml`)

`OTEL_SERVICE_NAME`, `OTEL_EXPORTER_OTLP_ENDPOINT`/`_PROTOCOL`, `OTEL_TRACES_EXPORTER`, `OTEL_TRACES_SAMPLER`
(+ `_ARG`), `OTEL_PROPAGATORS`, and `LOGGING_PATTERN_LEVEL` (puts `trace_id`/`span_id` in log lines).
Metrics and logs exporters are `none`.

## Roadmap

- [x] Services without tracing → OTel agent → Jaeger → head sampling experiments → Collector with tail sampling
- [ ] More tail-sampling policies (attribute match, `and`/`composite`), multi-replica with load-balancing exporter
- [ ] Metrics (Micrometer / OTel metrics) and a central dashboard (Prometheus/Grafana) fed by the Collector
- [ ] Persistent Jaeger storage

## Gotchas hit while building this

- Spring Boot 4 no longer auto-configures `RestClient.Builder` without the extra starter; service-a uses `RestClient.builder()`.
- Gateway starter is `spring-cloud-starter-gateway-server-webflux`, routes under `spring.cloud.gateway.server.webflux`.
- `tail_sampling` exists only in the **contrib** collector image.
- Jaeger traces are in memory; restarting the pod clears them.
