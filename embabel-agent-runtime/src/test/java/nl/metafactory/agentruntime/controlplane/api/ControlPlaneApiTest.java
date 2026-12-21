package nl.metafactory.agentruntime.controlplane.api;

import com.embabel.agent.api.tool.Tool;
import nl.metafactory.agentruntime.controlplane.FakeServer;
import nl.metafactory.agentruntime.controlplane.FakeServer.Answer;
import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.definition.tool.RegisteredAgentTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.util.FileSystemUtils;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static nl.metafactory.agentruntime.controlplane.FakeServer.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** The whole platform: agents made through the management API and run by the real Embabel engine. */
@SpringBootTest(properties = {"spring.config.location=file:src/main/resources/", "openjcockpit.secrets.key=" + ControlPlaneApiTest.KEY,
        "spring.datasource.url=jdbc:h2:mem:control-plane-api;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "openjcockpit.approvals.poll-interval=20ms"})
@ActiveProfiles({"standalone", "mock"})
@AutoConfigureMockMvc
class ControlPlaneApiTest {

    static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";

    static Path definitions;

    @TestConfiguration
    static class Tools {
        @Bean
        RegisteredAgentTool customerRead() {
            return new RegisteredAgentTool("customer.read",
                    Tool.create("customer_read", "Reads a customer", input -> Tool.Result.text("status A")));
        }
    }

    @DynamicPropertySource
    static void locations(DynamicPropertyRegistry registry) throws Exception {
        definitions = Files.createTempDirectory("control-plane-api");
        registry.add("openjcockpit.agent-definitions.local-root", () -> definitions.toString());
    }

    @Autowired MockMvc mockMvc;
    @Autowired JdbcClient jdbc;

    private FakeServer gateway;

    @BeforeEach
    void setUp() throws Exception {
        assertThat(KEY).isEqualTo(Workbench.KEY);
        gateway = FakeServer.openAi("Customer 7 has status A.", "customer_read", "{\"id\":7}");
        try (var files = Files.list(definitions)) {
            for (Path file : files.toList()) {
                FileSystemUtils.deleteRecursively(file);
            }
        }
        for (String table : List.of("agent_versions", "executions", "approval_requests", "audit_log", "secret_values")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        Files.createDirectories(definitions.resolve("agents"));
        call(admin(), HttpMethod.POST, "/definitions/agents", Map.of("id", "helper", "content", """
                ---
                id: helper
                name: Helper
                version: "1.0.0"
                description: Helps people
                model: agent-chat
                ---
                Help people.
                """), 201);
        create("secrets", "gateway-key", Map.of("source", "STORED"), "sk-gateway");
        create("llm-providers", "gateway", Map.of("type", "OPENAI_COMPATIBLE", "baseUrl", gateway.url() + "/v1",
                "credentialRef", "gateway-key"), null);
        create("model-profiles", "large", Map.of("providerRef", "gateway", "model", "large", "capabilities", List.of("TOOLS")), null);
        create("policies", "reading", Map.of("rules", List.of(Map.of("tools", List.of("customer.*"), "effect", "ALLOW"))), null);
        bind("support", Map.of());
    }

    @AfterEach
    void close() {
        gateway.close();
    }

    private static RequestPostProcessor user(String name, String role) {
        var converter = new nl.metafactory.common.security.KeycloakRealmRoleConverter();
        return jwt().jwt(token -> token.subject(name).claim("tenant_id", "acme")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(token -> converter.convert(token).getAuthorities());
    }

    private static RequestPostProcessor admin() {
        return user("alice", "openjcockpit-admin");
    }

    private static RequestPostProcessor viewer() {
        return user("victor", "openjcockpit-viewer");
    }

    private JsonNode call(RequestPostProcessor user, HttpMethod method, String path, Object body, int status) throws Exception {
        var request = request(method, "/api/management" + path).with(user);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        var response = mockMvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(method + " " + path + ": " + response.getContentAsString()).isEqualTo(status);
        assertThat(response.getContentAsString()).doesNotContain("sk-gateway");
        return response.getContentAsString().isEmpty() ? null : JSON.readTree(response.getContentAsString());
    }

    private JsonNode read(String path) throws Exception {
        return call(admin(), HttpMethod.GET, path, null, 200);
    }

    private JsonNode create(String kind, String name, Map<String, Object> spec, String secret) throws Exception {
        return create(kind, name, spec, secret, List.of());
    }

    private JsonNode create(String kind, String name, Map<String, Object> spec, String secret, List<String> tenants) throws Exception {
        var body = new HashMap<String, Object>(Map.of("metadata", Map.of("name", name, "enabled", true, "tenants", tenants), "spec", spec));
        body.put("secretValue", secret);
        return call(admin(), HttpMethod.POST, "/resources/" + kind, body, 201);
    }

    private void bind(String name, Map<String, Object> changes) throws Exception {
        var spec = new HashMap<String, Object>(Map.of("agentRef", "helper", "modelProfileRef", "large",
                "tools", List.of("customer.read"), "policies", List.of("reading"), "a2a", Map.of("enabled", true)));
        spec.putAll(changes);
        create("agent-bindings", name, spec, null, List.of("acme"));
    }

    private void publish(String name) throws Exception {
        assertThat(call(admin(), HttpMethod.POST, "/agents/" + name + "/publication", Map.of("note", "go"), 200)
                .path("version").path("status").asString()).isEqualTo("ACTIVE");
    }

    private JsonNode a2a(String agent) throws Exception {
        return JSON.readTree(mockMvc.perform(request(HttpMethod.POST, "/a2a/" + agent).with(admin())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"jsonrpc":"2.0","id":1,"method":"message/send","params":{"message":{"kind":"message",
                                 "role":"user","messageId":"m1","parts":[{"kind":"text","text":"How is customer 7?"}]}}}"""))
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void aPublishedAgentAnswersOverA2aWithItsOwnModelAndTool() throws Exception {
        assertThat(call(admin(), HttpMethod.POST, "/agents/support/validation", null, 200)).isEmpty();
        publish("support");

        assertThat(a2a("support").toString()).contains("Customer 7 has status A.");

        assertThat(gateway.requests).hasSize(2).allSatisfy(request ->
                assertThat(request.header("Authorization")).isEqualTo("Bearer sk-gateway"));
        assertThat(gateway.requests.getLast().body()).contains("status A");
        var run = read("/executions?agent=support").get(0);
        assertThat(run.path("status").asString()).isEqualTo("COMPLETED");
        assertThat(run.path("agentVersion").asString()).isEqualTo("1.0.0-b1");
        assertThat(run.path("model").asString()).isEqualTo("gateway/large");
        assertThat(run.path("modelCalls").asInt()).isEqualTo(2);
        assertThat(run.path("toolCalls").asInt()).isEqualTo(1);
        assertThat(run.path("inputTokens").asInt()).isEqualTo(22);
        var detail = read("/executions/" + run.path("id").asString());
        assertThat(detail.path("execution").path("input").asString()).isEqualTo("How is customer 7?");
        assertThat(detail.path("events")).extracting(event -> event.path("type").asString())
                .containsExactly("MODEL_CALL", "TOOL_CALL", "MODEL_CALL");

        String card = mockMvc.perform(request(HttpMethod.GET, "/a2a/support/.well-known/agent-card.json").with(admin()))
                .andReturn().getResponse().getContentAsString();
        assertThat(JSON.readTree(card).path("version").asString()).isEqualTo("1.0.0-b1");
        assertThat(JSON.readTree(card).path("description").asString()).isEqualTo("Helps people");
    }

    @Test
    void agentsAtDifferentProvidersRunAtTheSameTime() throws Exception {
        var both = new java.util.concurrent.CountDownLatch(2);
        try (var anthropic = new FakeServer(request -> {
            meet(both);
            return Answer.json("""
                    {"id":"m","type":"message","role":"assistant","model":"claude","stop_reason":"end_turn",
                     "content":[{"type":"text","text":"Hello from Anthropic"}],"usage":{"input_tokens":3,"output_tokens":2}}""");
        }); var ollama = new FakeServer(request -> {
            meet(both);
            return Answer.json("""
                    {"model":"local","created_at":"2026-01-01T00:00:00Z","done":true,"done_reason":"stop",
                     "message":{"role":"assistant","content":"Hello from Ollama"},"prompt_eval_count":3,"eval_count":2}""");
        })) {
            create("llm-providers", "anthropic", Map.of("type", "ANTHROPIC", "baseUrl", anthropic.url(), "credentialRef", "gateway-key"), null);
            create("llm-providers", "ollama", Map.of("type", "OLLAMA", "baseUrl", ollama.url()), null);
            create("model-profiles", "claude", Map.of("providerRef", "anthropic", "model", "claude"), null);
            create("model-profiles", "local", Map.of("providerRef", "ollama", "model", "local"), null);
            bind("one", Map.of("modelProfileRef", "claude", "tools", List.of()));
            bind("two", Map.of("modelProfileRef", "local", "tools", List.of()));
            publish("one");
            publish("two");

            var first = CompletableFuture.supplyAsync(() -> quietly("one"));
            var second = CompletableFuture.supplyAsync(() -> quietly("two"));

            assertThat(first.join()).contains("Hello from Anthropic");
            assertThat(second.join()).contains("Hello from Ollama");
        }
    }

    private static void meet(java.util.concurrent.CountDownLatch both) {
        both.countDown();
        try {
            assertThat(both.await(10, java.util.concurrent.TimeUnit.SECONDS)).as("both are running").isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private String quietly(String agent) {
        try {
            return a2a(agent).toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aToolCallWaitsForApproval() throws Exception {
        create("policies", "ask", Map.of("mandatory", true, "rules",
                List.of(Map.of("tools", List.of("customer.read"), "effect", "REQUIRE_APPROVAL", "reason", "personal data"))), null);
        String run = call(admin(), HttpMethod.POST, "/agents/support/test-runs",
                Map.of("tenant", "acme", "message", "How is customer 7?"), 202).path("executionId").asString();
        var pending = new AtomicReference<JsonNode>();
        await().until(() -> {
            pending.set(read("/approvals").path(0));
            return pending.get().path("status").asString("").equals("PENDING");
        });
        assertThat(read("/dashboard").path("pendingApprovals").asInt()).isEqualTo(1);
        assertThat(pending.get().path("toolInput").asString()).isEqualTo("{\"id\":7}");
        assertThat(pending.get().path("executionId").asString()).isEqualTo(run);

        String decision = "/approvals/" + pending.get().path("id").asString() + "/decision";
        call(viewer(), HttpMethod.POST, decision, Map.of("approve", true), 403);
        call(admin(), HttpMethod.POST, decision, Map.of("approve", true, "comment", "x".repeat(513)), 400);
        call(admin(), HttpMethod.POST, decision, Map.of("approve", true, "comment", "fine"), 200);

        await().until(() -> read("/executions/" + run).path("execution").path("status").asString().equals("COMPLETED"));
        assertThat(read("/executions/" + run).path("execution").path("agentVersion").asString()).isEqualTo("draft");
        assertThat(call(admin(), HttpMethod.POST, decision, Map.of("approve", false), 409).path("code").asString())
                .isEqualTo("APPROVAL_CLOSED");
        assertThat(read("/audit")).extracting(entry -> entry.path("action").asString()).contains("approved", "test-run");
    }

    @Test
    void aRejectedCallAndABlockedQuestionAreInTheHistory() throws Exception {
        create("guardrails", "no-seven", Map.of("type", "DENY_PATTERNS", "stages", List.of("INPUT"), "patterns", List.of("customer 7")), null);
        bind("strict", Map.of("guardrails", List.of("no-seven")));
        bind("limited", Map.of("execution", Map.of("maxIterations", 1)));
        publish("strict");
        publish("limited");

        assertThat(a2a("strict").has("error")).isTrue();
        assertThat(a2a("limited").has("error")).isTrue();

        var blocked = read("/executions/" + read("/executions?agent=strict").get(0).path("id").asString()).path("execution");
        assertThat(blocked.path("error").asString()).isEqualTo("blocked by a guardrail");
        assertThat(blocked.path("input").isNull()).isTrue();
        assertThat(read("/executions?agent=limited").get(0).path("error").asString()).isEqualTo("more than 1 model calls");
        assertThat(gateway.requests).as("only the first call of the limited agent").hasSize(1);
    }

    @Test
    void anAgentThatIsNotOfferedOverA2aIsNotFoundThere() throws Exception {
        bind("internal", Map.of("a2a", Map.of("enabled", false)));
        publish("internal");
        assertThat(a2a("internal").path("error").path("data").path("reason").asString()).isEqualTo("NOT_PUBLISHED");
        assertThat(mockMvc.perform(request(HttpMethod.GET, "/a2a/internal/.well-known/agent-card.json").with(admin()))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        jdbc.sql("UPDATE agent_versions SET snapshot = REPLACE(snapshot, '\"acme\"', '\"other\"')").update();
        assertThat(a2a("internal").has("error")).as("published for another tenant").isTrue();
        assertThat(read("/published-agents")).extracting(card -> card.path("agentId").asString()).containsExactly("internal");
    }

    @Test
    void checksConnectionsAndListsTools() throws Exception {
        assertThat(call(admin(), HttpMethod.POST, "/resources/llm-providers/gateway/check", null, 200).path("models"))
                .extracting(JsonNode::asString).containsExactly("large", "small");
        assertThat(read("/dashboard").path("providers").path("gateway").path("ok").asBoolean()).isTrue();
        try (var mcp = FakeServer.mcp(List.of("read"), params -> FakeServer.text("x"))) {
            create("mcp-servers", "files", Map.of("transport", "STREAMABLE_HTTP", "url", mcp.url() + "/mcp"), null);
            create("mcp-servers", "gone", Map.of("transport", "STREAMABLE_HTTP", "url", "http://127.0.0.1:1/mcp"), null);
            Files.writeString(definitions.resolve("mcp-servers/old.md"), "---\nname: Old\n---\nText");
            bind("reader", Map.of("mcpServers", List.of(Map.of("serverRef", "files", "allowedTools", List.of("read")))));
            assertThat(call(admin(), HttpMethod.POST, "/resources/mcp-servers/files/check", null, 200).path("tools").get(0)
                    .path("description").asString()).isEqualTo("Does read");
            assertThat(call(admin(), HttpMethod.POST, "/resources/mcp-servers/gone/check", null, 200).path("ok").asBoolean()).isFalse();
            assertThat(call(admin(), HttpMethod.POST, "/resources/mcp-servers/old/check", null, 400).path("code").asString())
                    .isEqualTo("RESOURCE_INVALID");
            var inventory = read("/tools");
            assertThat(inventory.path("tools")).extracting(tool -> tool.path("id").asString() + " " + tool.path("usedBy"))
                    .contains("customer.read [\"reader\",\"support\"]", "mcp.files.read [\"reader\"]");
            assertThat(inventory.path("unavailableServers").path("gone").asString()).contains("could not be reached");
        }
        create("a2a-agents", "other", Map.of("cardUrl", gateway.url()), null);
        assertThat(call(admin(), HttpMethod.POST, "/resources/a2a-agents/other/check", null, 200).path("error").asString())
                .contains("Agent Card");
    }

    @Test
    void managesVersionsAndProtectsWhatIsInUse() throws Exception {
        assertThat(call(admin(), HttpMethod.POST, "/agents/support/versions", Map.of(), 200).path("version").path("status").asString())
                .isEqualTo("DRAFT");
        call(admin(), HttpMethod.POST, "/agents/support/versions/1/status", Map.of("status", "VALIDATED"), 200);
        assertThat(call(admin(), HttpMethod.POST, "/agents/support/versions/1/status", Map.of("status", "ACTIVE"), 409)
                .path("code").asString()).isEqualTo("VERSION_STATE");
        call(admin(), HttpMethod.POST, "/agents/support/versions/1/status", Map.of(), 400);
        assertThat(call(viewer(), HttpMethod.GET, "/agents/support/versions", null, 200)).hasSize(1);

        var profile = read("/resources/model-profiles/large");
        assertThat(profile.path("usedBy").get(0).asString()).isEqualTo("agent-bindings/support");
        assertThat(call(admin(), HttpMethod.DELETE, "/resources/model-profiles/large?revision="
                + profile.path("resource").path("revision").asString(), null, 409).path("code").asString()).isEqualTo("RESOURCE_IN_USE");
        String revision = read("/definitions/agents/helper").path("revision").asString();
        assertThat(call(admin(), HttpMethod.DELETE, "/definitions/agents/helper?revision=" + revision, null, 409)
                .path("code").asString()).isEqualTo("RESOURCE_IN_USE");
        var binding = read("/resources/agent-bindings/support").path("resource");
        call(admin(), HttpMethod.PUT, "/resources/agent-bindings/support", Map.of("metadata", binding.path("metadata"),
                "spec", binding.path("spec"), "revision", binding.path("revision").asString()), 200);
        String current = read("/resources/agent-bindings/support").path("resource").path("revision").asString();
        call(admin(), HttpMethod.DELETE, "/resources/agent-bindings/support?revision=" + current, null, 204);
    }

    @Test
    void onlyAnAdminSeesContentAndChangesThings() throws Exception {
        for (String path : List.of("/resources/secrets", "/resources/llm-providers/gateway", "/executions", "/dashboard", "/tools", "/settings")) {
            call(viewer(), HttpMethod.GET, path, null, 200);
        }
        for (String path : List.of("/executions/some-id", "/approvals", "/audit")) {
            call(viewer(), HttpMethod.GET, path, null, 403);
        }
        call(viewer(), HttpMethod.POST, "/resources/secrets", Map.of(), 403);
        call(viewer(), HttpMethod.POST, "/agents/support/publication", Map.of(), 403);
        assertThat(read("/resources/secrets/gateway-key").path("hasValue").asBoolean()).isTrue();
        call(admin(), HttpMethod.GET, "/resources/unknown", null, 404);
        call(admin(), HttpMethod.GET, "/executions/some-id", null, 404);
        call(admin(), HttpMethod.POST, "/agents/support/test-runs", Map.of("tenant", "acme", "message", " "), 400);
        var settings = read("/settings");
        assertThat(settings.path("integrated").asBoolean()).isFalse();
        assertThat(settings.path("secretStorage").asBoolean()).isTrue();
        assertThat(settings.path("database").asString()).isEqualTo("MEMORY");
        assertThat(settings.path("modelRoles")).extracting(JsonNode::asString).contains("agent-chat");
        assertThat(settings.path("guardrails")).extracting(JsonNode::asString).contains("pii-protection");
    }
}
