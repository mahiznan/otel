#!/usr/bin/env bash
# Set the OTel sampler on one deployment and wait for the rollout.
#   set-sampler.sh <gateway|service-a|service-b> <sampler> [ratio]
# e.g. set-sampler.sh gateway parentbased_traceidratio 0.25
#      set-sampler.sh service-a always_off
# Samplers: always_on | always_off | traceidratio | parentbased_always_on |
#           parentbased_always_off | parentbased_traceidratio
# (Reset everything to the manifest values with: oc apply -f k8s/otel-playground.yaml)
set -euo pipefail
d="$1"; sampler="$2"; arg="${3:-}"
if [[ -n "$arg" ]]; then oc set env "deploy/$d" OTEL_TRACES_SAMPLER="$sampler" OTEL_TRACES_SAMPLER_ARG="$arg"
else oc set env "deploy/$d" OTEL_TRACES_SAMPLER="$sampler" OTEL_TRACES_SAMPLER_ARG-; fi
oc rollout status "deploy/$d" --timeout=150s | tail -1
