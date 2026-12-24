FROM node:22-bookworm-slim AS ui
WORKDIR /work/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/app.jsx frontend/style.css ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS source
WORKDIR /work
COPY pom.xml .
COPY src ./src
COPY --from=ui /work/src/main/resources/static/ ./src/main/resources/static/
RUN mvn -B -ntp -DskipTests package

FROM source AS tests
CMD ["mvn","-B","-ntp","test"]

FROM eclipse-temurin:21-jre-jammy AS runtime
WORKDIR /app
COPY --from=source /work/target/event-service-4.0.0.jar /app/event-service.jar
ENV SERVER_ADDRESS=0.0.0.0 GRPC_BIND=0.0.0.0
EXPOSE 8083 9094
USER 10001:10001
ENTRYPOINT ["java","-jar","/app/event-service.jar"]
