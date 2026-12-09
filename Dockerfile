FROM --platform=$BUILDPLATFORM maven:3.10-eclipse-temurin-25@sha256:b4410cb65ff3657c711920266bb61a6aa66604e844a60de1524410bf90c30a3e AS build
WORKDIR /workspace
COPY pom.xml .
COPY service-common service-common
COPY embabel-agent-runtime embabel-agent-runtime
RUN --mount=type=cache,target=/root/.m2 mvn -B --no-transfer-progress package -DskipTests

FROM eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c
WORKDIR /app
RUN useradd --system --uid 10001 --home-dir /app --shell /usr/sbin/nologin runtime
COPY --from=build /workspace/embabel-agent-runtime/target/embabel-agent-runtime-*.jar app.jar
COPY --from=build /workspace/embabel-agent-runtime/agent-definitions /agent-definitions
COPY --chmod=0755 docker/entrypoint.sh docker/healthcheck.sh /usr/local/bin/
USER 10001
EXPOSE 8082
ENV AGENT_DEFINITIONS_LOCAL_ROOT=/agent-definitions
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=10 \
  CMD ["/usr/local/bin/healthcheck.sh", "8082"]
ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
