package nl.metafactory.agentruntime.controlplane.resource;

import nl.metafactory.agentruntime.controlplane.spec.A2aAgentSpec;
import nl.metafactory.agentruntime.controlplane.spec.AgentBindingSpec;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec;
import nl.metafactory.agentruntime.controlplane.spec.McpServerSpec;
import nl.metafactory.agentruntime.controlplane.spec.ModelProfileSpec;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec;
import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec;
import nl.metafactory.agentruntime.controlplane.spec.SecretSpec;

import java.util.Arrays;
import java.util.Optional;

/** The typed resources of the control plane. Each is one file below the definition root. */
public enum ResourceKind {

    SECRET("secrets", "SecretReference", SecretSpec.class, false),
    LLM_PROVIDER("llm-providers", "LlmProvider", LlmProviderSpec.class, false),
    MODEL_PROFILE("model-profiles", "ModelProfile", ModelProfileSpec.class, false),
    MCP_SERVER("mcp-servers", "McpServer", McpServerSpec.class, true),
    GUARDRAIL("guardrails", "Guardrail", GuardrailSpec.class, true),
    POLICY("policies", "Policy", PolicySpec.class, true),
    AGENT_BINDING("agent-bindings", "AgentBinding", AgentBindingSpec.class, false),
    A2A_AGENT("a2a-agents", "A2aAgent", A2aAgentSpec.class, false);

    private final String directory;
    private final String documentKind;
    private final Class<? extends ResourceSpec> specType;
    private final boolean markdown;

    ResourceKind(String directory, String documentKind, Class<? extends ResourceSpec> specType, boolean markdown) {
        this.directory = directory;
        this.documentKind = documentKind;
        this.specType = specType;
        this.markdown = markdown;
    }

    /** Directory below the definition root, and the kind's name in the API. */
    public String directory() {
        return directory;
    }

    public String documentKind() {
        return documentKind;
    }

    public Class<? extends ResourceSpec> specType() {
        return specType;
    }

    /** A Markdown file with the resource in its frontmatter and free text below it; otherwise YAML. */
    public boolean markdown() {
        return markdown;
    }

    public String fileName(String id) {
        return id + (markdown ? ".md" : ".yaml");
    }

    public static Optional<ResourceKind> of(String directory) {
        return Arrays.stream(values()).filter(kind -> kind.directory.equals(directory)).findFirst();
    }
}
