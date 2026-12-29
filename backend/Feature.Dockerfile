FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 find src -type f -exec touch {} + && \
    mvn -B -ntp -Dmaven.test.skip=true package && \
    for file in src/main/resources/db/migration/*.sql; do \
      if [ -f "$file" ]; then test -s "target/classes/${file#src/main/resources/}" || exit 1; fi; \
    done

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /build/target/*.jar /app/service.jar
USER 10001:10001
ENTRYPOINT ["java","-jar","/app/service.jar"]
