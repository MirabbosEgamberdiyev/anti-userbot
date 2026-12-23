FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /workspace
COPY pom.xml .
COPY .mvn .mvn
COPY mvnw .
COPY core-app/pom.xml core-app/
COPY monitor-worker/pom.xml monitor-worker/
COPY monitor-worker/src monitor-worker/src
RUN --mount=type=cache,target=/root/.m2 chmod +x mvnw && ./mvnw -pl monitor-worker -Dmaven.test.skip=true -Dspotless.check.skip=true -Djava.net.preferIPv4Stack=true package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends libssl3 zlib1g curl && rm -rf /var/lib/apt/lists/*
RUN groupadd --system appgroup && useradd --system --gid appgroup appuser
WORKDIR /app
COPY --from=build /workspace/monitor-worker/target/monitor-worker-*.jar app.jar
RUN mkdir -p /var/lib/monitor-worker/tdlib && chown -R appuser:appgroup /app /var/lib/monitor-worker
USER appuser
EXPOSE 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
