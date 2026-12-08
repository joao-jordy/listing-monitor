# Build stage: full toolchain, never shipped. Pinned by digest for reproducible builds.
FROM maven@sha256:6cf6dbf7adbc1b36134edad7a1f0f0b3c1b2426f0ad9d1816e8aced6cee814c8 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package

# Runtime: distroless Java 25, nonroot (uid 65532), no shell, no package manager. Pinned by digest.
# Alternative: Docker Hardened Images (dhi.io/eclipse-temurin:25) after 'docker login dhi.io'.
FROM gcr.io/distroless/java25-debian13@sha256:4618e7a1a1f5177222985347e1ffd503076f6be5837b89c8fd02800bd8551bde
WORKDIR /app
COPY --from=build --chown=65532:65532 /src/target/listing-monitor-0.1.0.jar /app/app.jar
EXPOSE 8080
USER 65532:65532
ENTRYPOINT ["/usr/bin/java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
