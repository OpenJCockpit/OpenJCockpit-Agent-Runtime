package nl.metafactory.agentruntime.definition.runtime;

import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.definition.binding.AgentTenantBindings;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailPolicyEnforcer;
import nl.metafactory.agentruntime.definition.resolver.AgentDefinitionResolver;
import nl.metafactory.agentruntime.definition.resolver.FallbackPolicy;
import nl.metafactory.agentruntime.definition.resolver.ModelAliasCatalog;
import nl.metafactory.agentruntime.definition.resolver.SourceChainSelector;
import nl.metafactory.agentruntime.definition.skill.SkillPackageProvider;
import nl.metafactory.agentruntime.definition.skill.SkillResolver;
import nl.metafactory.agentruntime.definition.source.SnapshotAgentDefinitionProvider;
import nl.metafactory.agentruntime.definition.tool.ToolAccessPolicy;
import nl.metafactory.agentruntime.definition.tool.ToolRegistry;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;
import nl.metafactory.common.agentruntime.AgentExecutionRequest.DefinitionSnapshot;

import java.time.Clock;
import java.util.List;

public class CatalogAgentRuns {

    private final AgentTenantBindings bindings;
    private final AgentMarkdownParser parser;
    private final SkillPackageProvider skills;
    private final ToolRegistry tools;
    private final GuardrailPolicyEnforcer guardrails;
    private final ModelAliasCatalog models;
    private final ConfiguredDefinitionAgent agent;
    private final RunRecorder recorder;

    public CatalogAgentRuns(AgentTenantBindings bindings, AgentMarkdownParser parser, SkillPackageProvider skills,
                            ToolRegistry tools, GuardrailPolicyEnforcer guardrails, ModelAliasCatalog models,
                            ConfiguredDefinitionAgent agent) {
        this(bindings, parser, skills, tools, guardrails, models, agent, RunRecorder.NONE);
    }

    public CatalogAgentRuns(AgentTenantBindings bindings, AgentMarkdownParser parser, SkillPackageProvider skills,
                            ToolRegistry tools, GuardrailPolicyEnforcer guardrails, ModelAliasCatalog models,
                            ConfiguredDefinitionAgent agent, RunRecorder recorder) {
        this.recorder = recorder;
        this.bindings = bindings;
        this.parser = parser;
        this.skills = skills;
        this.tools = tools;
        this.guardrails = guardrails;
        this.models = models;
        this.agent = agent;
    }

    public AgentRunService forSnapshot(DefinitionSnapshot snapshot) {
        var selector = new SourceChainSelector(List.of(new SnapshotAgentDefinitionProvider(snapshot, parser)),
                FallbackPolicy.NONE);
        var resolver = new AgentDefinitionResolver(bindings, selector, new SkillResolver(List.of(skills)),
                new ToolAccessPolicy(tools), guardrails, models, Clock.systemUTC());
        return new AgentRunService(resolver, agent, recorder);
    }
}
