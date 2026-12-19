package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.FakeServer;
import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.controlplane.agent.AgentVersions.Status;
import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.model.DefinitionSource;
import nl.metafactory.agentruntime.definition.model.ResolutionFailure;
import nl.metafactory.agentruntime.definition.runtime.AgentRunService;
import nl.metafactory.agentruntime.definition.runtime.PreparedAgent;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static nl.metafactory.agentruntime.controlplane.FakeServer.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentLifecycleTest {

    @TempDir Path folder;
    private Workbench bench;
    private AgentPublishing publishing;
    private final AgentRunService runs = mock(AgentRunService.class);

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
        bench.agent("http://models/v1");
        publishing = new AgentPublishing(bench.snapshots, bench.assembler, bench.versions, bench.published, runs, bench.audit);
    }

    @AfterEach
    void close() {
        publishing.close();
        bench.mcp.close();
    }

    private List<String> problems() {
        return publishing.validate("support").stream().map(p -> p.severity() + " " + p.field() + ": " + p.message()).toList();
    }

    private static ResolutionFailure failure(ThrowingCallable call) {
        return catchThrowableOfType(AgentResolutionException.class, call).failure();
    }

    private static String code(ThrowingCallable call) {
        return catchThrowableOfType(ControlPlaneException.class, call).code();
    }

    private PreparedAgent active() {
        return bench.published.find("acme", "support").orElseThrow();
    }

    @Test
    void publishesAnAgentThatRunsWithWhatItsBindingChose() {
        assertThat(problems()).isEmpty();
        assertThat(bench.published.find("acme", "support")).isEmpty();

        var published = publishing.publish("support", "first", "alice");

        assertThat(published.problems()).isEmpty();
        assertThat(published.version().status()).isEqualTo(Status.ACTIVE);
        assertThat(published.version().createdBy()).isEqualTo("alice");
        assertThat(published.version().activatedAt()).isEqualTo(bench.clock.now);
        var agent = active();
        assertThat(agent.definition().agentId()).isEqualTo("support");
        assertThat(agent.definition().version()).isEqualTo("1.2.0-b1");
        assertThat(agent.definition().source()).isEqualTo(DefinitionSource.PUBLISHED);
        assertThat(agent.definition().contentHash()).isEqualTo(published.version().contentHash());
        assertThat(agent.definition().guardrailIds()).containsExactly("pii-protection");
        assertThat(agent.skills()).singleElement().satisfies(skill -> assertThat(skill.instructions()).contains("Look it up."));
        assertThat(agent.tools()).extracting(tool -> tool.id()).containsExactly("customer.read");
        assertThat(agent.managed().routes()).extracting(route -> route.label()).containsExactly("gateway/large");
        assertThat(failure(() -> bench.published.find("other", "support"))).isEqualTo(ResolutionFailure.TENANT_FORBIDDEN);
        assertThat(failure(() -> bench.published.find(null, "support"))).isEqualTo(ResolutionFailure.TENANT_FORBIDDEN);
        assertThat(bench.published.find("acme", "Not A Slug")).isEmpty();
    }

    @Test
    void theActiveVersionDoesNotFollowLaterChangesUntilTheyArePublished() {
        publishing.publish("support", null, "alice");
        bench.file("agents/helper.md", "broken");
        assertThat(publishing.publish("support", null, "alice").version()).isNull();
        assertThat(active().definition().instructions()).contains("Help people.");

        bench.agent("http://models/v1");
        bench.file("agents/helper.md", "---\nid: helper\nversion: \"2.0.0\"\ndescription: New\nmodel: agent-chat\n---\nBe brief.\n");
        assertThat(publishing.publish("support", null, "alice").version().version()).isEqualTo(2);
        assertThat(active().definition().instructions()).contains("Be brief.");
        assertThat(bench.versions.list("support")).extracting(AgentVersions.Version::status)
                .containsExactly(Status.ACTIVE, Status.DEPRECATED);

        publishing.move("support", 1, Status.ACTIVE, "bob");
        assertThat(active().definition().version()).as("rolled back").isEqualTo("1.2.0-b1");
        assertThat(bench.versions.active()).singleElement().satisfies(v -> assertThat(v.version()).isEqualTo(1));
        assertThat(bench.audit.list().getFirst().action()).isEqualTo("version-active");
    }

    @Test
    void aVersionOnlyTakesTheStepsOfItsLifecycle() {
        publishing.createVersion("support", null, "alice");
        for (var skipped : List.of(Status.PUBLISHED, Status.ACTIVE, Status.DEPRECATED, Status.DRAFT)) {
            assertThat(code(() -> publishing.move("support", 1, skipped, "alice"))).isEqualTo("VERSION_STATE");
        }
        publishing.move("support", 1, Status.VALIDATED, "alice");
        publishing.move("support", 1, Status.PUBLISHED, "alice");
        publishing.move("support", 1, Status.ACTIVE, "alice");
        assertThat(code(() -> publishing.move("support", 1, Status.ARCHIVED, "alice"))).isEqualTo("VERSION_STATE");
        publishing.move("support", 1, Status.DEPRECATED, "alice");
        assertThat(bench.published.find("acme", "support")).as("taken out of service").isEmpty();
        publishing.move("support", 1, Status.ARCHIVED, "alice");
        assertThat(code(() -> publishing.move("support", 1, Status.ACTIVE, "alice"))).isEqualTo("VERSION_STATE");
        assertThat(code(() -> publishing.move("support", 9, Status.DEPRECATED, "alice"))).isEqualTo("NOT_FOUND");
        assertThat(code(() -> bench.versions.move("support", 9, Status.DEPRECATED))).isEqualTo("NOT_FOUND");
    }

    @Test
    void saysEverythingThatIsWrongAtOnce() {
        bench.put(ResourceKind.GUARDRAIL, "short", Map.of("type", "MAX_LENGTH", "stages", List.of("INPUT"), "maxLength", 9),
                List.of("other"), true);
        bench.put(ResourceKind.POLICY, "off", Map.of("rules", List.of(Map.of("tools", List.of("*"), "effect", "ALLOW"))),
                List.of(), false);
        bench.file("mcp-servers/old.md", "---\nname: Old\n---\nText");
        bench.put(ResourceKind.SECRET, "key", Map.of("source", "ENV", "key", "OPENAI_API_KEY"));
        bench.put(ResourceKind.LLM_PROVIDER, "claude", Map.of("type", "ANTHROPIC", "credentialRef", "key"));
        bench.put(ResourceKind.MODEL_PROFILE, "sonnet", Map.of("providerRef", "claude", "model", "m", "temperature", 0.1));
        bench.put(ResourceKind.MODEL_PROFILE, "role", Map.of("role", "unknown", "capabilities", List.of("VISION"),
                "fallbacks", List.of("sonnet", "gone")));
        bench.bind(Map.of("agentVersion", "9", "modelProfileRef", "role", "skills", List.of("lookup", "missing"),
                "tools", List.of("customer.read", "customer.gone"), "guardrails", List.of("short"), "policies", List.of("off"),
                "requiredCapabilities", List.of("REASONING"),
                "mcpServers", List.of(Map.of("serverRef", "old", "allowedTools", List.of("A b", "a-b", "x".repeat(70))))));

        assertThat(problems()).contains(
                "ERROR agentVersion: the agent file has version 1.2.0, the binding asks for 9",
                "ERROR modelProfileRef: ModelProfile gone does not exist",
                "ERROR modelProfileRef: SecretReference key has no value",
                "ERROR modelProfileRef: this runtime has no model role unknown",
                "ERROR guardrails: Guardrail short is not available to tenant acme",
                "ERROR policies: Policy off is disabled",
                "ERROR mcpServers: McpServer old: it has no settings (spec) yet",
                "ERROR mcpServers: two tools have the same name",
                "ERROR tools: tool customer.gone does not exist",
                "WARNING modelProfileRef: model profile sonnet: Anthropic does not accept temperature and topP, so they are ignored",
                "WARNING policies: calls of customer.read will be denied: no policy allows this tool")
                .anyMatch(p -> p.startsWith("ERROR skills:")).anyMatch(p -> p.contains("is too long for a model"))
                .anyMatch(p -> p.contains("profile role does not have") && p.contains("REASONING") && p.contains("TOOLS"));

        bench.bind(Map.of("agentRef", "nobody", "modelProfileRef", "nothing"), List.of());
        assertThat(problems()).contains("ERROR tenants: choose at least one tenant that may use this agent",
                "ERROR modelProfileRef: ModelProfile nothing does not exist").anyMatch(p -> p.startsWith("ERROR agentRef:"));
    }

    @Test
    void warnsAboutWhatWillNotWorkWellAtRunTime() {
        bench.put(ResourceKind.MODEL_PROFILE, "plain", Map.of("role", "agent-chat"));
        bench.put(ResourceKind.POLICY, "ask", Map.of("rules", List.of(Map.of("tools", List.of("customer.*"),
                "effect", "REQUIRE_APPROVAL"))));
        bench.bind(Map.of("modelProfileRef", "plain", "policies", List.of("ask")));
        assertThat(bench.snapshots.capture("support").problems()).extracting(Problem::message).containsExactly(
                "model profile plain does not say whether the model can use tools",
                "a call of customer.read can wait 900 seconds for approval, but a run ends after 600");

        bench.put(ResourceKind.POLICY, "never", Map.of("mandatory", true, "rules",
                List.of(Map.of("tools", List.of("customer.*"), "effect", "DENY"))));
        assertThat(bench.snapshots.capture("support").problems()).extracting(Problem::message)
                .contains("calls of customer.read will be denied: policy never");
    }

    @Test
    void aBrokenBindingCannotBeCaptured() {
        bench.file("agent-bindings/support.yaml", "spec: {agentRef: helper}");
        assertThat(problems()).containsExactly("ERROR binding: modelProfileRef is required");
        assertThat(code(() -> publishing.test("support", null, "acme", "hi", "alice"))).isEqualTo("AGENT_NOT_RUNNABLE");
        assertThat(code(() -> publishing.validate("unknown"))).isEqualTo("NOT_FOUND");
        bench.file("agent-bindings/support.yaml",
                "metadata: {name: support, enabled: false}\nspec: {agentRef: helper, modelProfileRef: large}");
        assertThat(problems()).containsExactly("ERROR binding: it is disabled");
    }

    @Test
    void usesOnlyTheChosenToolsOfAnMcpServer() {
        try (var server = FakeServer.mcp(List.of("read", "delete"), params -> text("ok"))) {
            bench.put(ResourceKind.MCP_SERVER, "files", Map.of("transport", "STREAMABLE_HTTP", "url", server.url() + "/mcp"));
            bench.bind(Map.of("mcpServers", List.of(Map.of("serverRef", "files", "allowedTools", List.of("read")))));
            publishing.publish("support", null, "alice");
            assertThat(active().tools()).extracting(tool -> tool.id()).containsExactly("customer.read", "mcp.files.read");

            bench.bind(Map.of("mcpServers", List.of(Map.of("serverRef", "files", "allowedTools", List.of("read", "rename")))));
            var failed = publishing.publish("support", null, "alice");
            assertThat(failed.version()).isNull();
            assertThat(failed.problems()).extracting(Problem::message)
                    .containsExactly("MCP server files does not offer tool rename");
            assertThat(bench.versions.active("support").orElseThrow().version()).as("the active version stays").isEqualTo(1);
            assertThat(bench.versions.get("support", 2).status()).isEqualTo(Status.DRAFT);

            // switching the server off works at once, also for what is already published
            bench.put(ResourceKind.MCP_SERVER, "files",
                    Map.of("transport", "STREAMABLE_HTTP", "url", server.url() + "/mcp"), List.of(), false);
            assertThat(failure(this::active)).isEqualTo(ResolutionFailure.UNAVAILABLE);
            bench.put(ResourceKind.MCP_SERVER, "files", Map.of("transport", "STREAMABLE_HTTP", "url", server.url() + "/mcp"));
        }
        bench.mcp.close();
        assertThat(failure(this::active)).as("the server is gone").isEqualTo(ResolutionFailure.UNAVAILABLE);
    }

    @Test
    void aLiveAgentCanBeSwitchedOffButNotDeleted() {
        publishing.publish("support", null, "alice");
        var binding = bench.store.get(ResourceKind.AGENT_BINDING, "support");
        assertThat(code(() -> bench.service.delete(ResourceKind.AGENT_BINDING, "support", binding.revision(), "alice")))
                .isEqualTo("RESOURCE_IN_USE");
        bench.put(ResourceKind.AGENT_BINDING, "support",
                Map.of("agentRef", "helper", "modelProfileRef", "large"), List.of("acme"), false);
        assertThat(failure(this::active)).isEqualTo(ResolutionFailure.UNAVAILABLE);

        publishing.move("support", 1, Status.DEPRECATED, "alice");
        bench.service.delete(ResourceKind.AGENT_BINDING, "support",
                bench.store.get(ResourceKind.AGENT_BINDING, "support").revision(), "alice");
        assertThat(bench.store.find(ResourceKind.AGENT_BINDING, "support")).isEmpty();
    }

    @Test
    void aMandatoryPolicyAlsoBindsWhatWasPublishedBefore() {
        publishing.publish("support", null, "alice");
        assertThat(active().managed().policies().decide("customer.read").effect().name()).isEqualTo("ALLOW");
        bench.put(ResourceKind.POLICY, "stop", Map.of("mandatory", true, "rules",
                List.of(Map.of("tools", List.of("*"), "effect", "DENY"))));
        assertThat(active().managed().policies().decide("customer.read").effect().name()).isEqualTo("DENY");
    }

    @Test
    void secretsAreReadWhenARunStartsAndNotKeptInTheVersion() {
        bench.environment.put("OPENAI_API_KEY", "top-secret");
        bench.put(ResourceKind.SECRET, "key", Map.of("source", "ENV", "key", "OPENAI_API_KEY"));
        bench.put(ResourceKind.LLM_PROVIDER, "gateway", Map.of("type", "OPENAI", "credentialRef", "key"));
        bench.put(ResourceKind.GUARDRAIL, "leaks", Map.of("type", "SECRET_LEAKAGE", "stages", List.of("OUTPUT")));
        bench.bind(Map.of("guardrails", List.of("leaks")));
        publishing.publish("support", null, "alice");

        assertThat(bench.db.jdbc.sql("SELECT snapshot FROM agent_versions").query(String.class).single())
                .contains("\"credentialRef\":\"key\"").doesNotContain("top-secret");
        assertThat(active().definition().guardrailIds()).containsExactlyInAnyOrder("pii-protection", "leaks");
        assertThat(bench.published.usersOf(ResourceKind.SECRET, "key")).containsExactly("support");
        assertThat(bench.published.usersOf(ResourceKind.SECRET, "other")).isEmpty();
        bench.environment.clear();
        assertThat(failure(this::active)).isEqualTo(ResolutionFailure.UNAVAILABLE);
    }

    @Test
    void aVersionThatCannotRunAnymoreIsNotActivated() {
        publishing.publish("support", null, "alice");
        var snapshot = bench.versions.snapshot(bench.versions.active("support").orElseThrow());
        assertThat(failure(() -> bench.assembler.assemble(new AgentSnapshot(snapshot.binding(), snapshot.agentMarkdown(),
                snapshot.skills(), List.of()), "acme", "1", "hash"))).isEqualTo(ResolutionFailure.INVALID);
        var binding = new AgentSnapshot.Item("agent-bindings", "support", snapshot.binding().metadata(),
                FakeServer.JSON.readTree(snapshot.binding().spec().toString().replace("customer.read", "customer.gone")));
        assertThat(failure(() -> bench.assembler.assemble(new AgentSnapshot(binding, snapshot.agentMarkdown(),
                snapshot.skills(), snapshot.resources()), "acme", "1", "hash"))).isEqualTo(ResolutionFailure.TOOL_DENIED);
    }

    @Test
    void describesPublishedAgentsForAgentCards() {
        publishing.publish("support", null, "alice");
        var card = bench.published.card("acme", "support").orElseThrow();
        assertThat(card.description()).isEqualTo("Helps people");
        assertThat(card.a2a()).isTrue();
        assertThat(bench.published.cards()).containsExactly(card);
        assertThat(bench.published.a2aCards("acme")).containsExactly(card);
        assertThat(bench.published.a2aCards("other")).isEmpty();
        assertThat(bench.published.card("acme", "unknown")).isEmpty();
        assertThat(failure(() -> bench.published.card("other", "support"))).isEqualTo(ResolutionFailure.TENANT_FORBIDDEN);

        bench.put(ResourceKind.AGENT_BINDING, "support",
                Map.of("agentRef", "helper", "modelProfileRef", "large"), List.of("acme"), false);
        assertThat(bench.published.a2aCards("acme")).as("switched off").isEmpty();
        bench.bind(Map.of("a2a", Map.of("enabled", false)));
        publishing.publish("support", null, "alice");
        assertThat(bench.published.a2aCards("acme")).as("not published over A2A").isEmpty();
    }

    @Test
    void withoutTheDatabaseAnAgentIsUnavailableAndNotUnknown() {
        bench.db.jdbc.sql("DROP TABLE agent_versions").update();
        assertThat(failure(() -> bench.published.find("acme", "support"))).isEqualTo(ResolutionFailure.UNAVAILABLE);
        assertThat(failure(() -> bench.published.a2aCards("acme"))).isEqualTo(ResolutionFailure.UNAVAILABLE);
    }

    @Test
    void triesOutFilesAndVersionsWithoutActivatingThem() throws Exception {
        var started = new CountDownLatch(8);
        var release = new CountDownLatch(1);
        when(runs.run(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            started.countDown();
            release.await();
            throw new IllegalStateException("model down");
        });
        assertThat(code(() -> publishing.test("support", 4, "acme", "hi", "alice"))).isEqualTo("NOT_FOUND");
        assertThat(code(() -> publishing.test("support", null, "other", "hi", "alice"))).isEqualTo("AGENT_NOT_RUNNABLE");
        publishing.createVersion("support", null, "alice");

        assertThat(publishing.test("support", 1, "acme", "hi", "alice")).hasSize(36);
        for (int i = 0; i < 7; i++) {
            publishing.test("support", null, "acme", "hi", "alice");
        }
        started.await();
        assertThat(code(() -> publishing.test("support", null, "acme", "hi", "alice"))).isEqualTo("TOO_MANY_TEST_RUNS");
        release.countDown();
        org.awaitility.Awaitility.await().ignoreExceptions()
                .until(() -> publishing.test("support", null, "acme", "hi", "alice") != null);
        assertThat(bench.published.find("acme", "support")).isEmpty();
        assertThat(Files.exists(folder.resolve("agents/helper.md"))).isTrue();
    }

    @Test
    void readsTheCardOfAnAgentElsewhere() {
        var registry = new A2aRegistry(bench.secrets);
        bench.environment.put("OPENAI_API_KEY", "key-1");
        bench.put(ResourceKind.SECRET, "key", Map.of("source", "ENV", "key", "OPENAI_API_KEY"));
        try (var server = new FakeServer(request -> FakeServer.Answer.json(request.path().contains("agent-card")
                ? "{\"name\":\"Other\",\"url\":\"http://other\"}" : "{}"))) {
            var agent = bench.put(ResourceKind.A2A_AGENT, "other", Map.of("cardUrl", server.url() + "/agent-card.json", "credentialRef", "key"));
            assertThat(registry.discover(agent).card().path("name").asString()).isEqualTo("Other");
            assertThat(server.requests.getFirst().header("Authorization")).isEqualTo("Bearer key-1");
            assertThat(registry.discover(bench.put(ResourceKind.A2A_AGENT, "other", Map.of("cardUrl", server.url()))).error())
                    .isEqualTo("the address does not return an Agent Card");
        }
        assertThat(registry.discover(bench.put(ResourceKind.A2A_AGENT, "other", Map.of("cardUrl", "http://127.0.0.1:1"))).error())
                .isEqualTo("the Agent Card could not be read");
        bench.environment.clear();
        assertThat(registry.discover(bench.put(ResourceKind.A2A_AGENT, "other",
                Map.of("cardUrl", "http://127.0.0.1:1", "credentialRef", "key"))).error()).isEqualTo("secret key has no value");
    }
}
