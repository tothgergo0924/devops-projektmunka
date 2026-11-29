# syntax=docker/dockerfile:1

# 1) Build: Maven builds the Angular frontend (with its own pinned Node) and the Spring Boot jar.
#    Tests run in CI, not during the image build.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.npm \
    chmod +x mvnw && ./mvnw -B -ntp -DskipTests package

# 2) Runtime: only the JRE and the jar, running as a non-root user.
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/backend/target/app.jar app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
