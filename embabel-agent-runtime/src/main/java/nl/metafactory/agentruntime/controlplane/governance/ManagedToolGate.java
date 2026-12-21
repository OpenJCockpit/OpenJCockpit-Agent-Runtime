package nl.metafactory.agentruntime.controlplane.governance;

import com.embabel.agent.api.tool.Tool;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder.EventType;
import nl.metafactory.agentruntime.controlplane.llm.RunLimits;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec.Stage;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec.Effect;
import nl.metafactory.agentruntime.definition.runtime.RunContext;
import nl.metafactory.agentruntime.definition.runtime.ToolCallAuthorizer;

import java.util.List;
import java.util.Optional;

/**
 * Every tool call of a published agent: its limit, guardrails, policies, approval and, when the runtime is connected to
 * one, the decision of the external policy engine. The first refusal ends it.
 */
public final class ManagedToolGate implements ToolCallAuthorizer {

    private final BoundPolicies policies;
    private final List<ConfiguredGuardrail> guardrails;
    private final RunLimits limits;
    private final Approvals approvals;
    private final ToolCallAuthorizer external;

    /** @param external null when the runtime has no external policy engine */
    public ManagedToolGate(BoundPolicies policies, List<ConfiguredGuardrail> guardrails, RunLimits limits,
                           Approvals approvals, ToolCallAuthorizer external) {
        this.policies = policies;
        this.guardrails = List.copyOf(guardrails);
        this.limits = limits;
        this.approvals = approvals;
        this.external = external;
    }

    @Override
    public Decision authorize(RunContext run, String toolId) {
        return authorize(run, toolId, "", RunRecorder.NONE);
    }

    @Override
    public Decision authorize(RunContext run, String toolId, String input, RunRecorder recorder) {
        if (!limits.takeToolCall()) {
            return Decision.deny("the run used up its tool calls");
        }
        var blocked = problem(Stage.TOOL_INPUT, input);
        if (blocked.isPresent()) {
            return Decision.deny("guardrail: the input " + blocked.get());
        }
        var policy = policies.decide(toolId);
        if (policy.effect() == Effect.DENY) {
            return Decision.deny(policy.policyId() == null ? policy.reason() : "policy " + policy.policyId());
        }
        if (external != null) {
            var decision = external.authorize(run, toolId);
            if (!decision.allowed()) {
                return decision;
            }
        }
        if (policy.effect() == Effect.REQUIRE_APPROVAL) {
            recorder.event(run.runId(), EventType.APPROVAL, toolId, "requested by policy " + policy.policyId());
            var status = approvals.request(run, toolId, input, policy);
            recorder.event(run.runId(), EventType.APPROVAL, toolId, status.name());
            if (status != Approvals.Status.APPROVED) {
                return Decision.deny("approval " + status);
            }
        }
        return Decision.allow();
    }

    /** The result, or an error in its place when a guardrail blocks it. */
    @Override
    public Tool.Result inspect(Tool.Result result) {
        return problem(Stage.TOOL_OUTPUT, text(result))
                .map(problem -> Tool.Result.error("the result was blocked: it " + problem)).orElse(result);
    }

    private static String text(Tool.Result result) {
        return switch (result) {
            case Tool.Result.Text t -> t.getContent();
            case Tool.Result.WithArtifact a -> a.getContent();
            case Tool.Result.Error e -> e.getMessage();
        };
    }

    private Optional<String> problem(Stage stage, String text) {
        return guardrails.stream().map(guardrail -> guardrail.check(stage, text)).flatMap(Optional::stream).findFirst();
    }
}
