# CLAUDE.md

Learning playground for OpenTelemetry tracing and sampling on OpenShift (CRC). See `README.md` for the full picture.

## Layout
- `gateway/`, `service-a/`, `service-b/`: Spring Boot 4.2.0 / Spring Cloud 2026.0.0 Maven modules, Java 21 target.
- `k8s/`: OpenShift manifests (apps, Jaeger, Collector). `scripts/`: sampling harness and sampler switcher.
- `agent/opentelemetry-javaagent.jar` is git-ignored; fetch with `agent/download.sh`.

## Hard rules
- **No Micrometer and no Actuator.** Tracing is done only by the OTel Java agent (plus the OTel API/annotations for custom spans).
  Do not add `spring-boot-starter-actuator` or `micrometer-*` unless the user asks (the plan is to add metrics later).
- Never commit build output or the agent jar (`.gitignore` covers `target/`, `*.jar`).
- Keep agents on `OTEL_TRACES_SAMPLER=always_on` when the Collector does tail sampling; otherwise tail sampling is meaningless.
- Tail sampling requires a single collector replica (or trace-ID-aware load balancing).

## Build and deploy
```bash
mvn -q -DskipTests package
# build images from the REPO ROOT (Dockerfiles COPY agent/ and <module>/target/):
docker build -f <module>/Dockerfile -t default-route-openshift-image-registry.apps-crc.testing/my-project/<module>:<tag> .
docker push <same image>
oc apply -f k8s/otel-playground.yaml
```
- **Always bump the image tag** after rebuilding and update `k8s/otel-playground.yaml`; nodes cache `IfNotPresent` tags.
- Registry login: `oc whoami -t | docker login -u developer --password-stdin default-route-openshift-image-registry.apps-crc.testing`.
- In-cluster image path is `image-registry.openshift-image-registry.svc:5000/my-project/<module>:<tag>`.
- Namespace is `my-project` and also hosts an unrelated `hello-world` app: do not touch it.
- All pods listen on 8080; the gateway reaches services via `SERVICE_A_URL` / `SERVICE_B_URL` env vars.

## Verifying
- `python3 scripts/sampling-test.py 40` compares requests sent with traces in Jaeger (kept %, complete/partial, orphans).
- `scripts/set-sampler.sh <deploy> <sampler> [ratio]` changes a sampler; `oc apply -f k8s/otel-playground.yaml` resets it.
  Remove leftover `OTEL_TRACES_SAMPLER_ARG` with `oc set env deploy/<name> OTEL_TRACES_SAMPLER_ARG-`.
- Jaeger 2.x API is `/api/v3/...` (not `/api/services`). The `jaeger` service in Jaeger is its own self-tracing; ignore it.
- After changing the Collector ConfigMap: `oc apply -f k8s/otel-collector.yaml && oc rollout restart deploy/otel-collector`.
- Tail-sampled traces show up ~10 to 15 s after the request (`decision_wait: 10s` + agent batch delay), so wait before querying.

## Code conventions
- Keep the sample endpoints small and deterministic; each exists to produce a specific trace shape (see README table).
- service-a calls service-b with `RestClient.builder()` (Boot 4 does not auto-configure `RestClient.Builder` without an extra starter).
- Custom spans use `@WithSpan` / `@SpanAttribute` from `opentelemetry-instrumentation-annotations` (agent-handled, no Micrometer).
