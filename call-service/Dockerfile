FROM node:22-bookworm-slim AS frontend
WORKDIR /build/frontend
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline
COPY src/ src/
RUN rm -rf src/main/resources/static
COPY --from=frontend /build/src/main/resources/static/ src/main/resources/static/
RUN mvn -B -ntp -DskipTests clean package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* && groupadd -g 10001 circleup && useradd -u 10001 -g circleup -M -s /usr/sbin/nologin circleup
WORKDIR /app
COPY --from=build --chown=10001:10001 /build/target/call-service-0.1.0.jar /app/app.jar
USER 10001:10001
ENV SERVER_ADDRESS=0.0.0.0 CIRCLEUP_GRPC_ADDRESS=0.0.0.0 CIRCLEUP_MEMBERS=true
EXPOSE 8081 9091
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 CMD curl -fsS http://127.0.0.1:8081/api/v1/setup || exit 1
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75.0","-jar","/app/app.jar"]
