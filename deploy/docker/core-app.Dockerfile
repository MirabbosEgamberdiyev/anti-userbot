FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /workspace
COPY pom.xml .
COPY .mvn .mvn
COPY mvnw .
COPY core-app/pom.xml core-app/
COPY monitor-worker/pom.xml monitor-worker/
COPY core-app/src core-app/src
RUN --mount=type=cache,target=/root/.m2 chmod +x mvnw && ./mvnw -pl core-app -am -Dmaven.test.skip=true -Dspotless.check.skip=true -Djava.net.preferIPv4Stack=true package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
RUN groupadd --system appgroup && useradd --system --gid appgroup appuser
WORKDIR /app
COPY --from=build /workspace/core-app/target/core-app-*.jar app.jar
RUN chown -R appuser:appgroup /app
USER appuser
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
