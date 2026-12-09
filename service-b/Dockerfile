# Build from repo root:  docker build -f service-b/Dockerfile -t <image> .
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY agent/opentelemetry-javaagent.jar /app/otel-javaagent.jar
COPY service-b/target/service-b-0.0.1.jar app.jar
EXPOSE 8080
USER 1001
# Agent is attached via JAVA_TOOL_OPTIONS; all OTEL_* settings come from the Deployment env.
ENV JAVA_TOOL_OPTIONS="-javaagent:/app/otel-javaagent.jar"
ENTRYPOINT ["sh","-c","exec java $JAVA_OPTS -jar app.jar"]
