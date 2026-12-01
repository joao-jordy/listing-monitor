# Build stage: full toolchain, never shipped. Pinned by digest for reproducible builds.
FROM maven@sha256:a137daeb54bf7f7af6f4849f13485d5760be6246b4a2af064432c38deac3d27e AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package

# Runtime: distroless Java 25, nonroot (uid 65532), no shell, no package manager. Pinned by digest.
# Alternative: Docker Hardened Images (dhi.io/eclipse-temurin:25) after 'docker login dhi.io'.
FROM gcr.io/distroless/java25-debian13@sha256:2b69a4e2c905ec18cdf267f4b3821ac9feaf737dae588a190f918079b380e434
WORKDIR /app
COPY --from=build --chown=65532:65532 /src/target/listing-monitor-0.1.0.jar /app/app.jar
EXPOSE 8080
USER 65532:65532
ENTRYPOINT ["/usr/bin/java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
