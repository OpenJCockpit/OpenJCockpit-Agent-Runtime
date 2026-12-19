package nl.metafactory.agentruntime.controlplane.spec;

import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What an agent definition runs with. The binding's name is the id the agent is published under.
 *
 * @param agentVersion         refuse to publish another version of the definition
 * @param tools                ids of built-in tools
 * @param requiredCapabilities what the model must be able to do
 */
public record AgentBindingSpec(String agentRef, String agentVersion, String modelProfileRef, List<String> skills,
                               List<McpBinding> mcpServers, List<String> tools, List<String> guardrails,
                               List<String> policies, Set<Capability> requiredCapabilities, Execution execution,
                               A2a a2a) implements ResourceSpec {

    /** @param allowedTools names as the server reports them; only these are offered to the agent */
    public record McpBinding(String serverRef, List<String> allowedTools) {

        public McpBinding {
            allowedTools = ResourceSpec.list(allowedTools);
        }
    }

    public record Execution(Integer timeoutSeconds, Integer maxToolCalls, Integer maxIterations) {

        static final Execution DEFAULT = new Execution(null, null, null);

        public int timeout() {
            return timeoutSeconds == null ? 600 : timeoutSeconds;
        }

        public int toolCalls() {
            return maxToolCalls == null ? 50 : maxToolCalls;
        }

        /** Model calls in one run. Embabel itself stops at 20. */
        public int iterations() {
            return maxIterations == null ? 20 : maxIterations;
        }
    }

    public record A2a(boolean enabled) {
    }

    public AgentBindingSpec {
        skills = ResourceSpec.list(skills);
        mcpServers = ResourceSpec.list(mcpServers);
        tools = ResourceSpec.list(tools);
        guardrails = ResourceSpec.list(guardrails);
        policies = ResourceSpec.list(policies);
        requiredCapabilities = ResourceSpec.set(requiredCapabilities);
        execution = execution == null ? Execution.DEFAULT : execution;
        a2a = a2a == null ? new A2a(false) : a2a;
    }

    @Override
    public void validate() {
        ResourceSpec.slug(ResourceSpec.required(agentRef, "agentRef"), "agentRef");
        ResourceSpec.slug(ResourceSpec.required(modelProfileRef, "modelProfileRef"), "modelProfileRef");
        unique(skills, "skills");
        unique(tools, "tools");
        unique(guardrails, "guardrails");
        unique(policies, "policies");
        unique(mcpServers.stream().map(McpBinding::serverRef).toList(), "mcpServers");
        for (McpBinding server : mcpServers) {
            ResourceSpec.slug(ResourceSpec.required(server.serverRef(), "serverRef"), "serverRef");
            ResourceSpec.require(!server.allowedTools().isEmpty(),
                    "choose at least one tool of MCP server " + server.serverRef());
        }
        ResourceSpec.positive(execution.timeoutSeconds(), "timeoutSeconds");
        ResourceSpec.positive(execution.maxToolCalls(), "maxToolCalls");
        ResourceSpec.positive(execution.maxIterations(), "maxIterations");
        ResourceSpec.require(execution.iterations() <= 20, "maxIterations can be at most 20");
        ResourceSpec.require(execution.timeout() <= 3000, "timeoutSeconds can be at most 3000");
    }

    private static void unique(List<String> values, String field) {
        ResourceSpec.require(Set.copyOf(values).size() == values.size(), field + " contains a duplicate");
    }

    /** Not the definition and the skills, which are Markdown files and no resources. */
    @Override
    public List<Reference> references() {
        var references = new ArrayList<>(ResourceSpec.reference(ResourceKind.MODEL_PROFILE, modelProfileRef));
        mcpServers.forEach(server -> references.add(new Reference(ResourceKind.MCP_SERVER, server.serverRef())));
        guardrails.forEach(id -> references.add(new Reference(ResourceKind.GUARDRAIL, id)));
        policies.forEach(id -> references.add(new Reference(ResourceKind.POLICY, id)));
        return references;
    }
}
