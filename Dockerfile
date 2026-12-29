# syntax=docker/dockerfile:1

# Build stage: Maven and Java 21 are not needed on the host
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
# The cache mount keeps downloaded dependencies between builds
# Tests need a database, so they run separately: see docker-compose.test.yml
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

# Runtime stage
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/ai-service-0.0.1-SNAPSHOT.jar app.jar
# Evidence files. docker-compose.yml puts a volume here.
RUN mkdir -p /data/evidence && chown 10001 /data/evidence && chmod 700 /data/evidence
ENV EVIDENCE_DIR=/data/evidence
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
