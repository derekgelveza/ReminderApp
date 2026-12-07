# syntax=docker/dockerfile:1
# Multi-stage build: the runtime image has a JRE and the app jar only (no shell,
# no package manager, no build tools) and runs as a non-root user.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q package -DskipTests && cp target/*.jar /src/app.jar

FROM gcr.io/distroless/java21-debian12:nonroot
WORKDIR /app
COPY --from=build /src/app.jar /app/app.jar
USER nonroot:nonroot
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Djava.io.tmpdir=/tmp", "-Djava.security.egd=file:/dev/urandom", "-jar", "/app/app.jar"]
