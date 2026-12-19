# The shared libraries of the OpenJCockpit dashboard, for the management frontend. To build against a local checkout:
#   docker build --build-context openjcockpit-frontend=../OpenJCockpit-frontend .
FROM --platform=$BUILDPLATFORM scratch AS openjcockpit-frontend
ARG OPENJCOCKPIT_FRONTEND_REF=main
ADD https://github.com/OpenJCockpit/OpenJCockpit-frontend.git#${OPENJCOCKPIT_FRONTEND_REF} /

FROM --platform=$BUILDPLATFORM node:24-alpine@sha256:a34ab6d7f6f4813f4d0c5469d74685604b962fbdbf5793a7bc7b4998ecb867c8 AS frontend
WORKDIR /hub
COPY --from=openjcockpit-frontend module-federation.shared.ts tsconfig.base.json ./
COPY --from=openjcockpit-frontend scripts scripts
COPY --from=openjcockpit-frontend libs libs
WORKDIR /workspace/frontend
ENV OPENJCOCKPIT_FRONTEND_DIR=/hub
COPY frontend/package.json frontend/package-lock.json ./
COPY frontend/scripts scripts
RUN --mount=type=cache,target=/root/.npm npm ci
# The libraries find their dependencies from their own folder.
RUN ln -s /workspace/frontend/node_modules /hub/node_modules
COPY frontend .
RUN npm run build

FROM --platform=$BUILDPLATFORM maven:3.10-eclipse-temurin-25@sha256:6b176d4039894e4b53cad8b0c5db1bdcfd542dd3dfbc240670f24352f1878fb6 AS build
WORKDIR /workspace
COPY pom.xml .
COPY service-common service-common
COPY embabel-agent-runtime embabel-agent-runtime
RUN --mount=type=cache,target=/root/.m2 mvn -B --no-transfer-progress package -DskipTests

FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a
WORKDIR /app
RUN useradd --system --uid 10001 --home-dir /app --shell /usr/sbin/nologin runtime
COPY --from=build /workspace/embabel-agent-runtime/target/embabel-agent-runtime-*.jar app.jar
COPY --from=build /workspace/embabel-agent-runtime/agent-definitions /agent-definitions
COPY --from=frontend /workspace/frontend/dist /app/management-ui
COPY --chmod=0755 docker/entrypoint.sh docker/healthcheck.sh /usr/local/bin/
RUN install -d -o 10001 /data
USER 10001
EXPOSE 8082
ENV AGENT_DEFINITIONS_LOCAL_ROOT=/agent-definitions RUNTIME_DATA_DIR=/data
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=10 \
  CMD ["/usr/local/bin/healthcheck.sh", "8082"]
ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
