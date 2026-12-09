#!/usr/bin/env bash
# Downloads the OTel Java agent used by the Dockerfiles (not stored in git).
set -euo pipefail
VERSION="${1:-2.34.0}"
cd "$(dirname "$0")"
curl -fsSL -o opentelemetry-javaagent.jar \
  "https://repo1.maven.org/maven2/io/opentelemetry/javaagent/opentelemetry-javaagent/${VERSION}/opentelemetry-javaagent-${VERSION}.jar"
echo "Downloaded opentelemetry-javaagent ${VERSION}"
