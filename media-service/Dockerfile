# syntax=docker/dockerfile:1

# =============================================================================
# Stage 1: Build executable Spring Boot JAR using Maven Wrapper & Java 21 JDK
# =============================================================================
FROM eclipse-temurin:21-jdk-noble AS builder

WORKDIR /workspace

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl unzip ca-certificates \
    && rm -rf /var/lib/apt/lists/*

COPY mvnw pom.xml ./
COPY .mvn ./.mvn

RUN sed -i 's/\r$//' mvnw .mvn/wrapper/maven-wrapper.properties \
    && chmod +x mvnw \
    && ./mvnw -B dependency:go-offline

COPY src ./src

RUN ./mvnw -B package -DskipTests \
    && find target -maxdepth 1 -type f -name '*.jar' ! -name '*.original' -exec cp {} /workspace/app.jar \;

# =============================================================================
# Stage 2: Minimal non-root Java 21 JRE runtime image
# =============================================================================
FROM eclipse-temurin:21-jre-noble AS runtime

WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system appgroup \
    && useradd --system --gid appgroup --no-create-home --shell /usr/sbin/nologin appuser \
    && chown appuser:appgroup /app

COPY --from=builder --chown=appuser:appgroup /workspace/app.jar /app/app.jar

ENV SERVER_PORT=8082

USER appuser:appgroup

EXPOSE 8082

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
    CMD curl -fsS http://127.0.0.1:${SERVER_PORT:-8082}/actuator/health/readiness || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
