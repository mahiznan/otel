FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/service-a-0.0.1.jar app.jar
EXPOSE 8080
USER 1001
ENTRYPOINT ["sh","-c","exec java $JAVA_OPTS -jar app.jar"]
