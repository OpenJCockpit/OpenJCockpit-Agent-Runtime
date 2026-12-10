# OpenJCockpit Agent Runtime

The **execution plane** of [OpenJCockpit](https://github.com/OpenJCockpit/OpenJCockpit): a standalone Spring Boot
application and Docker image (`openjcockpit/embabel-agent-runtime`) that runs configuration-driven agents on the
[Embabel](https://github.com/embabel/embabel-agent) agent platform.

## Modules

| Module                  | Role                                                                                              |
|-------------------------|---------------------------------------------------------------------------------------------------|
| `service-common`        | Shared library: agent definition format, runtime API contracts, OAuth clients, resource-server security. Kept in sync with the OpenJCockpit platform, whose `embabel-agent-service` speaks the same contracts. |
| `embabel-agent-runtime` | The runtime application. Depends on `service-common` only.                                        |

The runtime owns:

- Embabel initialisation (`@EnableAgents`) and `ConfiguredDefinitionAgent`;
- definition resolution (`definition/**`): served definitions and skills in `embabel-agent-runtime/agent-definitions/`
  (shipped in the image at `/agent-definitions`), last-known-good cache, catalogue snapshots sent by the agent service;
- LLM routes (`config/**`: LiteLLM gateway, direct Ollama, OpenAI, agent model aliases) and definition drafts;
- tools (`ToolRegistry`, bind-time allowlist, agent git tools via LiteLLM) and guardrails;
- inbound A2A (`/a2a/{agentId}`, Agent Cards) and the internal execution API (`/internal/v1/**`);
- the in-memory execution registry (one run per execution id, status endpoint).

Its only database holds the **A2A tasks** of non-blocking `message/send` calls (table `a2a_tasks`, Flyway-managed):
Postgres database `agent_runtime` in the `local` and `prod` profiles (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`), an
embedded H2 database in the `mock`, `standalone` and `dev` profiles. Tenant bindings, the scope of active workflow runs and tool-call policy decisions are read
from `embabel-agent-service` (`EMBABEL_AGENT_SERVICE_BASE_URL`) with the runtime's own Keycloak client
(`openjcockpit-agent-runtime`). When the agent service is not configured, every lookup fails closed: the runtime
starts and reports ready, but refuses agent runs, unless it runs with the `standalone` profile.

## Standalone profile

`SPRING_PROFILES_ACTIVE=standalone` runs the seeded agents without the OpenJCockpit platform:

| Concern          | Platform (`local`, `prod`)                      | `standalone`                                                                    |
|------------------|-------------------------------------------------|---------------------------------------------------------------------------------|
| Tenant bindings  | `embabel-agent-service`                         | `openjcockpit.standalone.tenant-bindings` in `application-standalone.yml`: the four delivery agents for tenant `STANDALONE_TENANT` (default `local`) |
| Model aliases    | `agent-chat`, `customer-chat` via LiteLLM       | Same aliases, mapped to the coding model (`OLLAMA_MODEL`)                       |
| Coding LLM route | `gateway` (LiteLLM)                             | `direct` (Ollama at `OLLAMA_BASE_URL`); `LLM_CODING_ROUTE=gateway` switches back |
| Inbound A2A      | Enabled by the profile                          | Enabled; Agent Cards advertise `A2A_PUBLIC_BASE_URL` (default `http://localhost:8082`) |
| Tool calls       | Decided per call by the platform's policy (OPA) | Denied: without a policy decision point every tool call fails closed, and agents answer from their input |

Callers still need a JWT from the configured Keycloak realm (`KEYCLOAK_URL`, `KEYCLOAK_REALM`) with the tenant claim
(`tenant_id`), unless `ENABLE_KEYCLOAK=false`: then no Keycloak is used and every request is permitted as the local
identity. The seeded definitions use the same model aliases, tools and guardrails in both modes, so the platform's
LiteLLM registration keeps matching them.

## Requirements

- JDK 25 and Maven 3.9+
- Docker 23+ (BuildKit) for the image

## Build and test

```bash
mvn clean verify
```

`verify` runs all tests and enforces **100 % JaCoCo line coverage** per module (reports in
`*/target/site/jacoco/index.html`). Always build from `clean`: a stale `target/` can hide a coverage failure.

## Run locally

Without an explicit Spring profile the runtime starts with the `mock` profile (`spring.profiles.default`): a
deterministic in-memory LLM answers every model name and role, so no API key, Ollama, LiteLLM or network is needed.
Text requests are answered with `[mock] Mock response to: <user message>`; structured output (`createObject`) is
generated from the JSON schema Embabel sends, so it always deserialises into the requested type. Embeddings and
streaming fail explicitly. Any explicitly selected profile (`standalone`, `local`, `dev`, `prod`) uses the real
providers instead and never the mock; `prod` refuses to start next to `mock`, `dev` or `local`, and requires
`OPENAI_API_KEY`.

The `dev` profile runs the runtime on a workstation without Keycloak or the agent service: Spring Security
accepts every request as a fixed local identity (`developer`, tenant `local`), and the `standalone` profile is
pulled in for the seeded tenant bindings. The definitions are read from `embabel-agent-runtime/agent-definitions`.
Never use `dev` outside a developer machine. Without `dev` every API call needs a Keycloak-issued JWT.

| Goal                                           | Profiles     |
|------------------------------------------------|--------------|
| Start without any AI provider                  | _(none)_     |
| Invoke agents locally: no Keycloak, no AI      | `dev,mock`   |
| Invoke agents locally against real providers   | `dev`        |

From IntelliJ: open the project folder (Maven import) and run **EmbabelAgentRuntimeApplication (dev, mock LLM)**
(`.run/`). Remove `mock` from its active profiles (and set `OPENAI_API_KEY`, `LLM_CODING_ROUTE`, `OLLAMA_*`)
to use real providers.

From the command line:

```bash
SPRING_PROFILES_ACTIVE=dev,mock mvn -pl embabel-agent-runtime -am spring-boot:run
```

## Run in Docker

```bash
cp .env.example .env
docker build -t openjcockpit/embabel-agent-runtime:local .
docker run --rm --name embabel-agent-runtime -p 8092:8082 --env-file .env \
  --add-host host.docker.internal:host-gateway \
  openjcockpit/embabel-agent-runtime:local
curl http://localhost:8092/actuator/health/readiness
```

The image runs as UID 10001, ships the seeded agent definitions at `/agent-definitions` and has a `HEALTHCHECK`
on the readiness endpoint.

| Mount                                    | Purpose                                                                                       |
|------------------------------------------|-----------------------------------------------------------------------------------------------|
| `/agent-definitions` (read-only)         | Replaces the shipped agent definitions and skills.                                            |
| `/etc/openjcockpit/tls/tls.crt`, `tls.key` | Serve HTTPS on the application port. Both must be present; one alone stops the container.   |
| `/etc/openjcockpit/tls/ca.crt`           | Extra CA certificates trusted for outgoing calls (for example a private root CA).            |

`TLS_CERT_FILE`, `TLS_KEY_FILE`, `TLS_CA_FILE` and `TLS_KEY_PASSWORD` override the TLS defaults. Renewed server
certificates are reloaded without a restart; changes to trusted certificates apply after a restart. A separate
`MANAGEMENT_PORT` stays HTTP unless `MANAGEMENT_SERVER_SSL_ENABLED=true`.

## Configuration

| Variable                                  | Default                                   | Purpose                                                    |
|-------------------------------------------|-------------------------------------------|------------------------------------------------------------|
| `SPRING_PROFILES_ACTIVE`                  | _(none)_                                  | `standalone` without the platform, `local` for the OpenJCockpit compose stack, `prod` for deployments (no fallbacks; placeholders rejected). |
| `STANDALONE_TENANT`                       | `local`                                   | Tenant the `standalone` profile binds the seeded agents to. |
| `AI_PROVIDER`                             | `LiteLLM`                                 | `LiteLLM`: models through the gateway (below). `OpenAI` / `Anthropic`: every model role (default, coding, `best`, `cheapest`, `agent-chat`, `customer-chat`) runs on `AI_MODEL` directly at that provider, without LiteLLM. `Other`: no model; startup and every model call log `Not configured` and the call fails. Ignored by the `mock` profile. |
| `AI_MODEL`                                | _(blank)_                                 | The model for `OpenAI` / `Anthropic`, e.g. `gpt-4o` or `claude-sonnet-4-5`; required for those two. |
| `OPENAI_API_KEY`                          | _(required for `LiteLLM`, `OpenAI`)_      | OpenAI models (`best`, `cheapest`, embeddings; with `AI_PROVIDER=OpenAI` every role). |
| `ANTHROPIC_API_KEY`                       | _(required for `Anthropic`)_              | Anthropic models. `Anthropic` and `Other` have no embeddings. |
| `ENABLE_KEYCLOAK`                         | `true` (`dev` profile: `false`)           | `false`: no Keycloak at all. Every request is permitted (`permitAll`) as one fixed local identity (`DEV_USERNAME`, tenant `STANDALONE_TENANT`) and the agent service is not called, so tenant bindings must come from the `standalone` profile. Refused with `prod`. |
| `KEYCLOAK_URL`, `KEYCLOAK_REALM`          | `http://localhost:8080`, `openjcockpit`   | Keycloak realm: signing keys, token issuer and the runtime's token endpoint derive from it (`local` profile: `http://keycloak:8080`). |
| `KEYCLOAK_CLIENT_ID`                      | `openjcockpit-agent-runtime`              | The runtime's own client in that realm (client credentials towards the agent service and, when enabled, the LiteLLM gateway). |
| `KEYCLOAK_ISSUER`, `KEYCLOAK_JWK_SET_URI` | derived from the realm                    | Override when Keycloak's public address (the `iss` in tokens, `KC_HOSTNAME`) differs from `KEYCLOAK_URL`. |
| `LITELLM_BASE_URL`, `LITELLM_VIRTUAL_KEY` | `http://localhost:4000/v1`                | LiteLLM model gateway.                                     |
| `LITELLM_PROXY_URL`                       | _(blank; `local`: `http://litellm:4000`)_ | LiteLLM root for the git MCP tools (`/mcp-rest/tools/call`) in the `local` and `prod` profiles. |
| `LITELLM_LLM_KEYCLOAK_AUTH_ENABLED`       | `false`                                   | `true`: every LiteLLM-backed model call also carries the runtime's Keycloak service token. See [LiteLLM behind OAuth2 Proxy](#litellm-behind-oauth2-proxy-keycloak). |
| `LITELLM_MCP_KEYCLOAK_AUTH_ENABLED`       | `false`                                   | `true`: the same for every git MCP call through LiteLLM.  |
| `LLM_CODING_ROUTE`                        | `gateway`                                 | `direct` sends the coding model straight to Ollama.        |
| `OLLAMA_BASE_URL`, `OLLAMA_MODEL`         | `http://localhost:11434`, `qwen3.6:27b`   | Coding model.                                              |
| `EMBABEL_AGENT_SERVICE_BASE_URL`          | _(blank: fail closed)_                    | Management plane.                                          |
| `AGENT_RUNTIME_CLIENT_SECRET`             | _(blank)_                                 | Secret of `KEYCLOAK_CLIENT_ID`; `AGENT_RUNTIME_TOKEN_URL` overrides the derived token endpoint. |
| `A2A_ENABLED`, `A2A_PUBLIC_BASE_URL`      | `false`, _(blank)_                        | Inbound A2A and the address advertised in Agent Cards.     |
| `AGENT_DEFINITIONS_LOCAL_ROOT`            | `/agent-definitions`                      | Served definitions and skills.                             |

The full set lives in `embabel-agent-runtime/src/main/resources/application*.yml`.

### LiteLLM behind OAuth2 Proxy (Keycloak)

When LiteLLM is reached directly (the default), the virtual key is the only credential: models send it as
`Authorization: Bearer <virtual key>`, git MCP calls as `x-litellm-api-key: Bearer <virtual key>`.

When the gateway sits behind Nginx and OAuth2 Proxy, which validate Keycloak access tokens, enable Keycloak
authentication of the gateway. Every request to the gateway then carries two credentials:

```http
Authorization: Bearer <Keycloak access token of the runtime>
x-litellm-api-key: Bearer <LITELLM_VIRTUAL_KEY>
```

`Authorization` authenticates the runtime to OAuth2 Proxy; the virtual key still authorizes models, agents and MCP
servers inside LiteLLM. The token is the runtime's own service token: the identity it already uses for the
management plane (`KEYCLOAK_CLIENT_ID`, `AGENT_RUNTIME_CLIENT_SECRET`, `KEYCLOAK_TOKEN_URL` in `prod`,
`AGENT_RUNTIME_TOKEN_URL` otherwise), with one shared token cache that refreshes before expiry. It is never an
inbound caller's token. No extra secret and no LiteLLM master key are needed.

| Switch                              | Applies to                                                                            |
|-------------------------------------|---------------------------------------------------------------------------------------|
| `LITELLM_LLM_KEYCLOAK_AUTH_ENABLED` | Every LiteLLM-backed model: the coding/default model and each agent model alias (`agent-chat`, `customer-chat`), blocking and streaming. |
| `LITELLM_MCP_KEYCLOAK_AUTH_ENABLED` | Git MCP tool calls (`POST /mcp-rest/tools/call`).                                    |

Enabled, the runtime fails closed: a missing service identity, a failing token endpoint, an empty token or a missing
virtual key refuses the call before anything is sent, with no fallback to the virtual key alone. Model credentials
go only to the origin of the configured gateway URL, and redirects are never followed, so neither credential can
reach another host (for example an OAuth2 Proxy sign-in redirect). Direct OpenAI, Anthropic and Ollama models never
receive them.

Production (`.env` / Docker Compose `environment:` of the runtime), next to the existing
`AGENT_RUNTIME_CLIENT_SECRET` and `LITELLM_VIRTUAL_KEY` secrets:

```dotenv
LITELLM_LLM_KEYCLOAK_AUTH_ENABLED=true
LITELLM_MCP_KEYCLOAK_AUTH_ENABLED=true
KEYCLOAK_CLIENT_ID=openjcockpit-agent-runtime
KEYCLOAK_TOKEN_URL=https://iam.openjcockpit.nl/realms/cockpit/protocol/openid-connect/token
LITELLM_BASE_URL=https://llm.openjcockpit.nl/v1
LITELLM_PROXY_URL=https://llm.openjcockpit.nl
```

The access token of `openjcockpit-agent-runtime` must carry the audience OAuth2 Proxy expects for the gateway
(`cockpit-llm`, added by the client's `audience-litellm` mapper); otherwise OAuth2 Proxy answers 401 although a token
is sent. The log line `LiteLLM model gateway: Keycloak service authentication enabled (service identity configured)`
confirms the setting at startup; refusals are logged as `litellm.gateway.auth.refused reason=...` without any
credential.

Safe diagnostics: keep `org.springframework.web.client`, `org.springframework.http`, `okhttp3` and
`com.openai` below DEBUG in shared environments. Their DEBUG output can contain the token request (client secret),
access tokens, the virtual key and prompts. `nl.metafactory.agentruntime` at DEBUG is safe.

## Quality

- **ISO 25010:** security (deny-by-default, fail-closed lookups, non-root image, no secrets in logs),
  reliability (bounded timeouts and retries, graceful shutdown, readiness probe), maintainability (one module per
  responsibility, the runtime depends only on shared contracts) and testability (100 % line coverage gate).
- **Comments:** code speaks for itself; comments only accompany non-trivial algorithms.

## Use within the OpenJCockpit platform

The platform's `docker-compose.yml` builds this image from a checkout of this repository next to the OpenJCockpit
checkout (`AGENT_RUNTIME_DIR` overrides the location). The platform's backend CI checks out `main` of this repository
to verify its Compose and LiteLLM wiring against the seeded agent definitions, `application-local.yml` and the A2A
protocol version, so changes to those must be matched by a change in the platform.

## CI and releases

| Workflow            | Trigger                    | What it does                                                                  |
|---------------------|----------------------------|-------------------------------------------------------------------------------|
| `ci.yml`            | pull request, push to main | `mvn clean verify`, shellcheck, image build and non-root check; `ci-summary` gate. |
| `release-image.yml` | tag `vX.Y.Z`               | Builds, scans (Trivy, fixable CRITICAL blocks) and pushes `ghcr.io/openjcockpit/embabel-agent-runtime:vX.Y.Z`. |
| `renovate.yml`      | hourly                     | Dependency updates (`RENOVATE_TOKEN` secret).                                 |

## License

Apache License 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE).
