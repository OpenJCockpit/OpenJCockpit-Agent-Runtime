package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.governance.Approvals;
import nl.metafactory.agentruntime.controlplane.governance.BoundPolicies;
import nl.metafactory.agentruntime.controlplane.governance.ConfiguredGuardrail;
import nl.metafactory.agentruntime.controlplane.llm.ModelRoute;
import nl.metafactory.agentruntime.controlplane.llm.ModelRouter;
import nl.metafactory.agentruntime.controlplane.mcp.McpConnections;
import nl.metafactory.agentruntime.controlplane.resource.ResourceCodec;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.spec.AgentBindingSpec;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec;
import nl.metafactory.agentruntime.controlplane.spec.McpServerSpec;
import nl.metafactory.agentruntime.controlplane.spec.ModelProfileSpec;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec;
import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailPolicyEnforcer;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.model.DefinitionSource;
import nl.metafactory.agentruntime.definition.model.ResolutionFailure;
import nl.metafactory.agentruntime.definition.model.ResolvedAgentDefinition;
import nl.metafactory.agentruntime.definition.runtime.PreparedAgent;
import nl.metafactory.agentruntime.definition.skill.SkillPackage;
import nl.metafactory.agentruntime.definition.tool.RegisteredAgentTool;
import nl.metafactory.agentruntime.definition.tool.ToolRegistry;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

/** Turns a snapshot into what Embabel runs: real models, tools, guardrails and policies. */
public class AgentAssembler {

    private final ResourceStore resources;
    private final ResourceCodec codec;
    private final AgentSnapshots snapshots;
    private final AgentMarkdownParser agents;
    private final ModelRouter models;
    private final ToolRegistry tools;
    private final McpConnections mcp;
    private final GuardrailPolicyEnforcer guardrails;
    private final Approvals approvals;
    private final boolean externalPolicy;
    private final Clock clock;

    public AgentAssembler(ResourceStore resources, ResourceCodec codec, AgentSnapshots snapshots,
                          AgentMarkdownParser agents, ModelRouter models, ToolRegistry tools, McpConnections mcp,
                          GuardrailPolicyEnforcer guardrails, Approvals approvals, boolean externalPolicy, Clock clock) {
        this.resources = resources;
        this.codec = codec;
        this.snapshots = snapshots;
        this.agents = agents;
        this.models = models;
        this.tools = tools;
        this.mcp = mcp;
        this.guardrails = guardrails;
        this.approvals = approvals;
        this.externalPolicy = externalPolicy;
        this.clock = clock;
    }

    /** @param version what the run is recorded with, such as {@code 1.0.0-b3} */
    public PreparedAgent assemble(AgentSnapshot snapshot, String tenant, String version, String contentHash) {
        String id = snapshot.binding().id();
        if (tenant == null || !snapshot.binding().metadata().tenants().contains(tenant)) {
            throw failure(ResolutionFailure.TENANT_FORBIDDEN, "agent " + id + " is not published for this tenant");
        }
        refuseDisabled(snapshot);
        var binding = spec(snapshot.binding(), ResourceKind.AGENT_BINDING, AgentBindingSpec.class);
        var agent = agents.parse(snapshot.agentMarkdown());
        var routes = routes(snapshot, binding);
        var configured = snapshot.all(ResourceKind.GUARDRAIL).stream()
                .map(item -> new ConfiguredGuardrail(item.id(), spec(item, ResourceKind.GUARDRAIL, GuardrailSpec.class)))
                .toList();
        var guardrailIds = new LinkedHashSet<>(agent.guardrails());
        guardrailIds.addAll(binding.guardrails());
        var enforced = guardrails.with(configured).enforce(id, binding.modelProfileRef(), List.copyOf(guardrailIds));
        var bound = tools(snapshot, binding);
        var definition = new ResolvedAgentDefinition(id, tenant, agent.instructions(), binding.modelProfileRef(),
                snapshot.skills().stream().map(SkillPackage::id).toList(),
                bound.stream().map(RegisteredAgentTool::id).toList(), enforced.guardrailIds(), DefinitionSource.PUBLISHED,
                version, contentHash, clock.instant(), enforced.executors(), List.of());
        return new PreparedAgent(definition, snapshot.skills(), bound, enforced.guardRails(), agent.description(),
                new ManagedAgent(routes, policies(snapshot), configured, binding.execution(), approvals, externalPolicy));
    }

    /** Disabling an agent, or a provider or server it was published with, stops it. */
    private void refuseDisabled(AgentSnapshot snapshot) {
        refuseDisabled(ResourceKind.AGENT_BINDING, snapshot.binding());
        for (var kind : List.of(ResourceKind.LLM_PROVIDER, ResourceKind.MCP_SERVER)) {
            snapshot.all(kind).forEach(item -> refuseDisabled(kind, item));
        }
    }

    /** False when the agent itself was disabled after it was published. */
    boolean enabled(AgentSnapshot snapshot) {
        return !disabled(ResourceKind.AGENT_BINDING, snapshot.binding());
    }

    private boolean disabled(ResourceKind kind, AgentSnapshot.Item item) {
        return resources.find(kind, item.id()).filter(now -> !now.metadata().enabled()).isPresent();
    }

    private void refuseDisabled(ResourceKind kind, AgentSnapshot.Item item) {
        if (disabled(kind, item)) {
            throw failure(ResolutionFailure.UNAVAILABLE, kind.documentKind() + " " + item.id() + " is disabled");
        }
    }

    private List<ModelRoute> routes(AgentSnapshot snapshot, AgentBindingSpec binding) {
        var ids = new ArrayList<>(List.of(binding.modelProfileRef()));
        ids.addAll(profile(snapshot, binding.modelProfileRef()).fallbacks());
        try {
            return ids.stream().distinct().map(id -> {
                var profile = profile(snapshot, id);
                return models.route(id, profile, profile.providerRef(), profile.providerRef() == null ? null
                        : spec(item(snapshot, ResourceKind.LLM_PROVIDER, profile.providerRef()), ResourceKind.LLM_PROVIDER,
                        LlmProviderSpec.class));
            }).toList();
        } catch (SecretResolver.SecretUnavailableException e) {
            throw failure(ResolutionFailure.UNAVAILABLE, e.getMessage());
        }
    }

    private ModelProfileSpec profile(AgentSnapshot snapshot, String id) {
        return spec(item(snapshot, ResourceKind.MODEL_PROFILE, id), ResourceKind.MODEL_PROFILE, ModelProfileSpec.class);
    }

    private List<RegisteredAgentTool> tools(AgentSnapshot snapshot, AgentBindingSpec binding) {
        var bound = new ArrayList<RegisteredAgentTool>();
        for (String id : binding.tools()) {
            bound.add(tools.find(id).orElseThrow(() ->
                    failure(ResolutionFailure.TOOL_DENIED, "tool " + id + " does not exist")));
        }
        for (var reference : binding.mcpServers()) {
            var server = spec(item(snapshot, ResourceKind.MCP_SERVER, reference.serverRef()), ResourceKind.MCP_SERVER,
                    McpServerSpec.class);
            try {
                var offered = mcp.tools(reference.serverRef(), server, false);
                for (String name : reference.allowedTools()) {
                    bound.add(offered.stream().filter(tool -> tool.name().equals(name)).findFirst()
                            .map(tool -> mcp.bind(reference.serverRef(), server, tool))
                            .orElseThrow(() -> failure(ResolutionFailure.UNAVAILABLE,
                                    "MCP server " + reference.serverRef() + " does not offer tool " + name)));
                }
            } catch (McpConnections.McpUnavailableException e) {
                throw failure(ResolutionFailure.UNAVAILABLE, e.getMessage());
            }
        }
        return bound;
    }

    private BoundPolicies policies(AgentSnapshot snapshot) {
        var policies = new LinkedHashMap<String, PolicySpec>();
        snapshot.all(ResourceKind.POLICY).forEach(item ->
                policies.put(item.id(), spec(item, ResourceKind.POLICY, PolicySpec.class)));
        policies.putAll(snapshots.mandatoryPolicies());
        return new BoundPolicies(policies);
    }

    private static AgentSnapshot.Item item(AgentSnapshot snapshot, ResourceKind kind, String id) {
        return snapshot.find(kind, id).orElseThrow(() ->
                failure(ResolutionFailure.INVALID, kind.documentKind() + " " + id + " is not part of this version"));
    }

    private <T extends ResourceSpec> T spec(AgentSnapshot.Item item, ResourceKind kind, Class<T> type) {
        return type.cast(codec.typed(kind, item.spec()));
    }

    private static AgentResolutionException failure(ResolutionFailure failure, String message) {
        return new AgentResolutionException(failure, message);
    }
}
