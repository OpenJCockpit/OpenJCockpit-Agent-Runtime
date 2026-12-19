package nl.metafactory.agentruntime.controlplane.governance;

import nl.metafactory.agentruntime.controlplane.spec.PolicySpec;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec.Effect;

import java.util.Map;

/** The policies of one agent, by id. */
public record BoundPolicies(Map<String, PolicySpec> policies) {

    /** @param policyId null when no rule matches */
    public record Decision(Effect effect, String policyId, String reason, int approvalTimeoutSeconds) {
    }

    public BoundPolicies {
        policies = Map.copyOf(policies);
    }

    /** The strictest matching rule; without any, the tool is denied. */
    public Decision decide(String toolId) {
        Decision strictest = null;
        for (var policy : policies.entrySet()) {
            for (var rule : policy.getValue().rules()) {
                if (rule.matches(toolId) && (strictest == null || rule.effect().compareTo(strictest.effect()) > 0)) {
                    strictest = new Decision(rule.effect(), policy.getKey(), rule.reason(),
                            policy.getValue().approvalTimeout());
                }
            }
        }
        return strictest == null ? new Decision(Effect.DENY, null, "no policy allows this tool", 0) : strictest;
    }
}
