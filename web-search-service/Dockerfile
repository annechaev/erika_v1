FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre-jammy
# curl: used by the docker-compose healthcheck probe.
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /build/target/web-search-service-0.1.0-jar-with-dependencies.jar ./app.jar
EXPOSE 9004
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
