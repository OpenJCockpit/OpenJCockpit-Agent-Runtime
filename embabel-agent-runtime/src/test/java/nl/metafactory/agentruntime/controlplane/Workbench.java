package nl.metafactory.agentruntime.controlplane;

import com.embabel.agent.api.tool.Tool;
import io.micrometer.observation.ObservationRegistry;
import nl.metafactory.agentruntime.a2a.TaskStoreDatabase;
import nl.metafactory.agentruntime.controlplane.agent.AgentAssembler;
import nl.metafactory.agentruntime.controlplane.agent.AgentSnapshots;
import nl.metafactory.agentruntime.controlplane.agent.AgentVersions;
import nl.metafactory.agentruntime.controlplane.agent.PublishedAgents;
import nl.metafactory.agentruntime.controlplane.governance.Approvals;
import nl.metafactory.agentruntime.controlplane.history.AuditLog;
import nl.metafactory.agentruntime.controlplane.history.Executions;
import nl.metafactory.agentruntime.controlplane.llm.ChatModels;
import nl.metafactory.agentruntime.controlplane.llm.ModelRouter;
import nl.metafactory.agentruntime.controlplane.mcp.McpConnections;
import nl.metafactory.agentruntime.controlplane.resource.ResourceCodec;
import nl.metafactory.agentruntime.controlplane.resource.ResourceDocument;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceMetadata;
import nl.metafactory.agentruntime.controlplane.resource.ResourceService;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.controlplane.secret.SecretProperties;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.secret.SecretVault;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailPolicyEnforcer;
import nl.metafactory.agentruntime.definition.guardrail.PiiProtectionGuardrail;
import nl.metafactory.agentruntime.definition.resolver.ModelAliasCatalog;
import nl.metafactory.agentruntime.definition.skill.LocalSkillInventory;
import nl.metafactory.agentruntime.definition.skill.SkillMarkdownParser;
import nl.metafactory.agentruntime.definition.source.LocalMarkdownAgentDefinitionProvider;
import nl.metafactory.agentruntime.definition.tool.RegisteredAgentTool;
import nl.metafactory.agentruntime.definition.tool.ToolRegistry;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;
import nl.metafactory.common.agentdefinition.ConfinedRoot;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The control plane on a temporary folder and database, without Spring. */
public final class Workbench {

    public static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    /** A clock that only moves when told to. */
    public static final class TestClock extends Clock {
        public Instant now = Instant.parse("2026-12-01T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    public final TestClock clock = new TestClock();
    public final TaskStoreDatabase db = new TaskStoreDatabase();
    public final Map<String, String> environment = new ConcurrentHashMap<>();
    public final Path path;
    public final ResourceCodec codec = new ResourceCodec();
    public final ResourceStore store;
    public final SecretVault vault;
    public final SecretResolver secrets;
    public final AuditLog audit;
    public final Executions executions;
    public final Approvals approvals;
    public final McpConnections mcp;
    public final AgentVersions versions;
    public final AgentSnapshots snapshots;
    public final AgentAssembler assembler;
    public final PublishedAgents published;
    public final ResourceService service;

    public Workbench(Path path) {
        this.path = path;
        var root = new ConfinedRoot(path);
        var agents = new AgentMarkdownParser();
        var tools = new ToolRegistry(List.of(new RegisteredAgentTool("customer.read",
                Tool.create("customer_read", "Reads a customer", input -> Tool.Result.text("status A")))));
        var guardrails = new GuardrailPolicyEnforcer(List.of(new PiiProtectionGuardrail()), Set.of());
        store = new ResourceStore(root, codec);
        vault = new SecretVault(db.jdbc, KEY, clock);
        secrets = new SecretResolver(store, vault,
                new SecretProperties(KEY, List.of("OPENAI_API_KEY", "RUNTIME_SECRET_*"), path.resolve("mounted").toString()),
                environment::get);
        audit = new AuditLog(db.jdbc, clock);
        executions = new Executions(db.jdbc, clock, Duration.ofDays(30));
        approvals = new Approvals(db.jdbc, clock, Duration.ofMillis(10));
        mcp = new McpConnections(secrets, clock);
        versions = new AgentVersions(db.jdbc, new TransactionTemplate(new DataSourceTransactionManager(db.dataSource)), clock);
        snapshots = new AgentSnapshots(store, new LocalMarkdownAgentDefinitionProvider(root, agents),
                new LocalSkillInventory(root, new SkillMarkdownParser()), tools, guardrails,
                new ModelAliasCatalog(Set.of("agent-chat")), secrets);
        assembler = new AgentAssembler(store, codec, snapshots, agents, new ModelRouter(() -> null,
                new ChatModels(ObservationRegistry.NOOP), secrets), tools, mcp, guardrails, approvals, false, clock);
        published = new PublishedAgents(versions, assembler, agents, codec);
        service = new ResourceService(store, codec, vault, audit, guardrails.ids(), published::usersOf);
    }

    public ResourceDocument put(ResourceKind kind, String id, Map<String, Object> spec) {
        return put(kind, id, spec, List.of(), true);
    }

    /** Creates the resource, or replaces it. */
    public ResourceDocument put(ResourceKind kind, String id, Map<String, Object> spec, List<String> tenants,
                                boolean enabled) {
        var current = store.find(kind, id);
        var change = change(id, spec, tenants, enabled, current.map(ResourceDocument::revision).orElse(null));
        return current.isPresent() ? service.update(kind, id, change, "alice") : service.create(kind, change, "alice");
    }

    public static ResourceService.Change change(String id, Map<String, Object> spec, List<String> tenants,
                                                boolean enabled, String revision) {
        return new ResourceService.Change(new ResourceMetadata(id, null, null, null, null, tenants, enabled),
                FakeServer.JSON.valueToTree(spec), null, revision, null);
    }

    public void file(String name, String content) {
        try {
            Path file = path.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** An agent {@code support} for tenant {@code acme}, with a model at the given address, one skill and one tool. */
    public void agent(String modelUrl) {
        file("agents/helper.md", """
                ---
                id: helper
                name: Helper
                version: "1.2.0"
                description: Helps people
                model: agent-chat
                guardrails: [pii-protection]
                ---
                Help people.
                """);
        file("skills/lookup/SKILL.md", """
                ---
                name: lookup
                description: Looks things up
                ---
                Look it up.
                """);
        put(ResourceKind.LLM_PROVIDER, "gateway", Map.of("type", "OPENAI_COMPATIBLE", "baseUrl", modelUrl));
        put(ResourceKind.MODEL_PROFILE, "large", Map.of("providerRef", "gateway", "model", "large",
                "capabilities", List.of("TOOLS")));
        put(ResourceKind.POLICY, "reading", Map.of("rules", List.of(Map.of("tools", List.of("*.read"), "effect", "ALLOW"))));
        bind(Map.of());
    }

    /** Changes the binding of {@link #agent}. */
    public void bind(Map<String, Object> changes) {
        bind(changes, List.of("acme"));
    }

    public void bind(Map<String, Object> changes, List<String> tenants) {
        var spec = new java.util.HashMap<String, Object>(Map.of("agentRef", "helper", "modelProfileRef", "large",
                "skills", List.of("lookup"), "tools", List.of("customer.read"), "policies", List.of("reading"),
                "a2a", Map.of("enabled", true)));
        spec.putAll(changes);
        put(ResourceKind.AGENT_BINDING, "support", spec, tenants, true);
    }
}
