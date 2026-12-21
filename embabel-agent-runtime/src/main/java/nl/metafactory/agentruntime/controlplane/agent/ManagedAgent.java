package nl.metafactory.agentruntime.controlplane.agent;

import com.embabel.common.ai.model.LlmOptions;
import nl.metafactory.agentruntime.controlplane.governance.Approvals;
import nl.metafactory.agentruntime.controlplane.governance.BoundPolicies;
import nl.metafactory.agentruntime.controlplane.governance.ConfiguredGuardrail;
import nl.metafactory.agentruntime.controlplane.governance.ManagedToolGate;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.controlplane.llm.ModelRoute;
import nl.metafactory.agentruntime.controlplane.llm.ModelRouter;
import nl.metafactory.agentruntime.controlplane.llm.RunLimits;
import nl.metafactory.agentruntime.controlplane.spec.AgentBindingSpec;
import nl.metafactory.agentruntime.definition.runtime.RunContext;
import nl.metafactory.agentruntime.definition.runtime.ToolCallAuthorizer;

import java.time.Duration;
import java.util.List;

/** The executable part of a published agent: its models, policies, tool guardrails and limits. */
public record ManagedAgent(List<ModelRoute> routes, BoundPolicies policies, List<ConfiguredGuardrail> guardrails,
                           AgentBindingSpec.Execution execution, Approvals approvals, boolean externalPolicy) {

    /** What one run uses. */
    public record Run(LlmOptions llm, ToolCallAuthorizer gate) {
    }

    public Run start(RunContext run, RunRecorder recorder, ToolCallAuthorizer external) {
        var limits = new RunLimits(execution.iterations(), execution.toolCalls(), run.cancellation());
        return new Run(
                ModelRouter.llmFor(routes, limits, recorder, run.runId(), Duration.ofSeconds(execution.timeout())),
                new ManagedToolGate(policies, guardrails, limits, approvals, externalPolicy ? external : null));
    }
}
