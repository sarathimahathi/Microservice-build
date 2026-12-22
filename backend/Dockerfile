FROM maven:3.9-eclipse-temurin-21 AS build
ARG SERVICE
WORKDIR /app
COPY ${SERVICE}/ .
RUN --mount=type=cache,target=/root/.m2,sharing=locked mvn -B -ntp package
FROM eclipse-temurin:21-jre
COPY --from=build /app/target/*.jar /app.jar
USER 10001
ENTRYPOINT ["java","-jar","/app.jar"]
