package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.agent.AgentSnapshot.Item;
import nl.metafactory.agentruntime.controlplane.governance.BoundPolicies;
import nl.metafactory.agentruntime.controlplane.mcp.McpConnections;
import nl.metafactory.agentruntime.controlplane.resource.ResourceDocument;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.spec.AgentBindingSpec;
import nl.metafactory.agentruntime.controlplane.spec.Capability;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec;
import nl.metafactory.agentruntime.controlplane.spec.ModelProfileSpec;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec.Effect;
import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec.Reference;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailPolicyEnforcer;
import nl.metafactory.agentruntime.definition.resolver.ModelAliasCatalog;
import nl.metafactory.agentruntime.definition.skill.SkillPackage;
import nl.metafactory.agentruntime.definition.skill.SkillPackageProvider;
import nl.metafactory.agentruntime.definition.source.AgentDefinitionProvider;
import nl.metafactory.agentruntime.definition.tool.ToolRegistry;
import nl.metafactory.common.agentdefinition.AgentDefinitionDocument;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Collects what a binding refers to and says what is wrong with it. Makes no connections. */
public class AgentSnapshots {

    public record Capture(AgentSnapshot snapshot, List<Problem> problems) {

        public boolean hasErrors() {
            return problems.stream().anyMatch(problem -> problem.severity() == Problem.Severity.ERROR);
        }
    }

    private final ResourceStore resources;
    private final AgentDefinitionProvider agents;
    private final SkillPackageProvider skills;
    private final ToolRegistry tools;
    private final GuardrailPolicyEnforcer guardrails;
    private final ModelAliasCatalog roles;
    private final SecretResolver secrets;

    public AgentSnapshots(ResourceStore resources, AgentDefinitionProvider agents, SkillPackageProvider skills,
                          ToolRegistry tools, GuardrailPolicyEnforcer guardrails, ModelAliasCatalog roles,
                          SecretResolver secrets) {
        this.resources = resources;
        this.agents = agents;
        this.skills = skills;
        this.tools = tools;
        this.guardrails = guardrails;
        this.roles = roles;
        this.secrets = secrets;
    }

    public Capture capture(String bindingId) {
        var document = resources.get(ResourceKind.AGENT_BINDING, bindingId);
        var problems = new ArrayList<Problem>();
        if (!document.usable()) {
            problems.add(Problem.error("binding", document.problem() == null ? "it is disabled" : document.problem()));
            return new Capture(null, problems);
        }
        var binding = document.spec(AgentBindingSpec.class);
        List<String> tenants = document.metadata().tenants();
        if (tenants.isEmpty()) {
            problems.add(Problem.error("tenants", "choose at least one tenant that may use this agent"));
        }
        var agent = agents.lookup(binding.agentRef());
        if (agent.document() == null) {
            problems.add(Problem.error("agentRef", "agent " + binding.agentRef() + ": " + agent.reason()));
        } else {
            checkDefinition(agent.document(), binding, problems);
        }
        var found = collect(binding, agent.document(), tenants, problems);
        checkModels(binding, found, problems);
        checkTools(binding, found, problems);
        return new Capture(new AgentSnapshot(Item.of(document),
                agent.document() == null ? "" : agent.document().rawMarkdown(), skills(binding, problems),
                found.values().stream().map(Item::of).toList()), problems);
    }

    private static void checkDefinition(AgentDefinitionDocument agent, AgentBindingSpec binding, List<Problem> problems) {
        if (binding.agentVersion() != null && !binding.agentVersion().equals(agent.version())) {
            problems.add(Problem.error("agentVersion", "the agent file has version " + agent.version()
                    + ", the binding asks for " + binding.agentVersion()));
        }
    }

    private List<SkillPackage> skills(AgentBindingSpec binding, List<Problem> problems) {
        var found = new ArrayList<SkillPackage>();
        for (String id : binding.skills()) {
            var lookup = skills.lookup(id);
            if (lookup.skill() == null) {
                problems.add(Problem.error("skills", lookup.reason()));
            } else {
                found.add(lookup.skill());
            }
        }
        return found;
    }

    private Map<Reference, ResourceDocument> collect(AgentBindingSpec binding, AgentDefinitionDocument agent,
                                                     List<String> tenants, List<Problem> problems) {
        var found = new LinkedHashMap<Reference, ResourceDocument>();
        var seen = new LinkedHashSet<Reference>();
        var todo = new ArrayDeque<>(binding.references());
        if (agent != null) {
            agent.guardrails().forEach(id -> todo.add(new Reference(ResourceKind.GUARDRAIL, id)));
        }
        while (!todo.isEmpty()) {
            Reference reference = todo.poll();
            if (!seen.add(reference) || reference.kind() == ResourceKind.GUARDRAIL && guardrails.enforces(reference.id())) {
                continue;
            }
            String name = reference.kind().documentKind() + " " + reference.id();
            String field = field(reference.kind());
            var document = resources.find(reference.kind(), reference.id()).orElse(null);
            if (document == null) {
                problems.add(Problem.error(field, name + " does not exist"));
            } else if (!document.usable()) {
                problems.add(Problem.error(field, name + (document.problem() == null ? " is disabled"
                        : ": " + document.problem())));
            } else if (reference.kind() == ResourceKind.SECRET) {
                if (!secrets.available(reference.id())) {
                    problems.add(Problem.error(field, name + " has no value"));
                }
            } else {
                tenants.stream().filter(tenant -> !document.metadata().availableTo(tenant)).forEach(tenant ->
                        problems.add(Problem.error(field, name + " is not available to tenant " + tenant)));
                found.put(reference, document);
                todo.addAll(document.typed().references());
            }
        }
        return found;
    }

    private static String field(ResourceKind kind) {
        return switch (kind) {
            case MCP_SERVER -> "mcpServers";
            case GUARDRAIL -> "guardrails";
            case POLICY -> "policies";
            default -> "modelProfileRef";
        };
    }

    private void checkModels(AgentBindingSpec binding, Map<Reference, ResourceDocument> found, List<Problem> problems) {
        var primary = found.get(new Reference(ResourceKind.MODEL_PROFILE, binding.modelProfileRef()));
        if (primary == null) {
            return;
        }
        boolean usesTools = !binding.tools().isEmpty() || !binding.mcpServers().isEmpty() || !binding.skills().isEmpty();
        var profiles = new ArrayList<>(List.of(primary));
        for (String fallback : primary.spec(ModelProfileSpec.class).fallbacks()) {
            var profile = found.get(new Reference(ResourceKind.MODEL_PROFILE, fallback));
            if (profile != null) {
                profiles.add(profile);
            }
        }
        for (var document : profiles) {
            var profile = document.spec(ModelProfileSpec.class);
            if (profile.role() != null && !roles.contains(profile.role())) {
                problems.add(Problem.error("modelProfileRef", "this runtime has no model role " + profile.role()));
            }
            var provider = found.get(new Reference(ResourceKind.LLM_PROVIDER, profile.providerRef()));
            if (provider != null && provider.spec(LlmProviderSpec.class).type() == LlmProviderSpec.Type.ANTHROPIC
                    && (profile.temperature() != null || profile.topP() != null)) {
                problems.add(Problem.warning("modelProfileRef", "model profile " + document.id()
                        + ": Anthropic does not accept temperature and topP, so they are ignored"));
            }
            var missing = new LinkedHashSet<>(binding.requiredCapabilities());
            if (usesTools && !profile.capabilities().isEmpty()) {
                missing.add(Capability.TOOLS);
            }
            missing.removeAll(profile.capabilities());
            if (!missing.isEmpty()) {
                problems.add(Problem.error("modelProfileRef", "model profile " + document.id() + " does not have " + missing));
            } else if (usesTools && profile.capabilities().isEmpty()) {
                problems.add(Problem.warning("modelProfileRef", "model profile " + document.id()
                        + " does not say whether the model can use tools"));
            }
        }
    }

    private void checkTools(AgentBindingSpec binding, Map<Reference, ResourceDocument> found, List<Problem> problems) {
        for (String tool : binding.tools()) {
            if (tools.find(tool).isEmpty()) {
                problems.add(Problem.error("tools", "tool " + tool + " does not exist"));
            }
        }
        var ids = new ArrayList<>(binding.tools());
        for (var server : binding.mcpServers()) {
            for (String tool : server.allowedTools()) {
                if (McpConnections.bindable(server.serverRef(), tool)) {
                    ids.add(McpConnections.toolId(server.serverRef(), tool));
                } else {
                    problems.add(Problem.error("mcpServers", "the name of tool " + tool + " of " + server.serverRef()
                            + " is too long for a model"));
                }
            }
        }
        if (Set.copyOf(ids).size() != ids.size()) {
            problems.add(Problem.error("mcpServers", "two tools have the same name"));
        }
        var policies = new LinkedHashMap<String, PolicySpec>(mandatoryPolicies());
        found.forEach((reference, document) -> {
            if (reference.kind() == ResourceKind.POLICY) {
                policies.put(reference.id(), document.spec(PolicySpec.class));
            }
        });
        var bound = new BoundPolicies(policies);
        for (String tool : ids) {
            var decision = bound.decide(tool);
            if (decision.effect() == Effect.REQUIRE_APPROVAL
                    && decision.approvalTimeoutSeconds() > binding.execution().timeout()) {
                problems.add(Problem.warning("execution", "a call of " + tool + " can wait "
                        + decision.approvalTimeoutSeconds() + " seconds for approval, but a run ends after "
                        + binding.execution().timeout()));
            }
            if (decision.effect() == Effect.DENY) {
                problems.add(Problem.warning("policies", "calls of " + tool + " will be denied: "
                        + (decision.policyId() == null ? decision.reason() : "policy " + decision.policyId())));
            }
        }
    }

    /** Read from the files each time: a new mandatory policy also binds agents that were published before it. */
    Map<String, PolicySpec> mandatoryPolicies() {
        var mandatory = new LinkedHashMap<String, PolicySpec>();
        for (var document : resources.list(ResourceKind.POLICY)) {
            if (document.usable() && document.spec(PolicySpec.class).mandatory()) {
                mandatory.put(document.id(), document.spec(PolicySpec.class));
            }
        }
        return mandatory;
    }
}
