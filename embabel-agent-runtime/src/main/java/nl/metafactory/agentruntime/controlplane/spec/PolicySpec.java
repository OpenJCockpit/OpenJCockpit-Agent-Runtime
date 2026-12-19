package nl.metafactory.agentruntime.controlplane.spec;

import java.util.List;

/**
 * Which tools agents may call. The strictest matching rule of all policies wins; a tool no rule matches is denied.
 *
 * @param mandatory applies to every published agent, also without being bound
 */
public record PolicySpec(boolean mandatory, List<Rule> rules, Integer approvalTimeoutSeconds) implements ResourceSpec {

    /** From mild to strict. */
    public enum Effect { ALLOW, REQUIRE_APPROVAL, DENY }

    /** @param tools tool ids; {@code *} stands for any text */
    public record Rule(List<String> tools, Effect effect, String reason) {

        public Rule {
            tools = ResourceSpec.list(tools);
        }

        public boolean matches(String toolId) {
            return tools.stream().anyMatch(pattern ->
                    toolId.matches("\\Q" + pattern.replace("*", "\\E.*\\Q") + "\\E"));
        }
    }

    public PolicySpec {
        rules = ResourceSpec.list(rules);
    }

    @Override
    public void validate() {
        ResourceSpec.require(!rules.isEmpty(), "add at least one rule");
        for (Rule rule : rules) {
            ResourceSpec.required(rule.effect(), "effect");
            ResourceSpec.maxLength(rule.reason(), 512, "reason");
            ResourceSpec.require(!rule.tools().isEmpty(), "a rule needs at least one tool");
            ResourceSpec.require(rule.tools().stream().allMatch(tool -> tool.matches("[a-z0-9._*-]{1,128}")),
                    "a rule contains an invalid tool name");
        }
        ResourceSpec.positive(approvalTimeoutSeconds, "approvalTimeoutSeconds");
    }

    public int approvalTimeout() {
        return approvalTimeoutSeconds == null ? 900 : approvalTimeoutSeconds;
    }
}
