package nl.metafactory.agentruntime.controlplane.spec;

import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;

import java.util.List;
import java.util.Set;

/**
 * A check on text that blocks it when it fails.
 *
 * @param patterns       DENY_PATTERNS: RE2 expressions that must not occur
 * @param maxLength      MAX_LENGTH: in characters
 * @param requiredFields JSON_OUTPUT: fields the JSON object must have
 */
public record GuardrailSpec(Type type, Set<Stage> stages, List<String> patterns, Integer maxLength,
                            List<String> requiredFields) implements ResourceSpec {

    public enum Type { PII, SECRET_LEAKAGE, DENY_PATTERNS, MAX_LENGTH, JSON_OUTPUT }

    public enum Stage { INPUT, OUTPUT, TOOL_INPUT, TOOL_OUTPUT }

    public GuardrailSpec {
        stages = ResourceSpec.set(stages);
        patterns = ResourceSpec.list(patterns);
        requiredFields = ResourceSpec.list(requiredFields);
    }

    @Override
    public void validate() {
        ResourceSpec.required(type, "type");
        ResourceSpec.require(!stages.isEmpty(), "choose at least one stage");
        if (type == Type.DENY_PATTERNS) {
            ResourceSpec.require(!patterns.isEmpty(), "patterns is required");
            patterns.forEach(GuardrailSpec::compile);
        }
        if (type == Type.MAX_LENGTH) {
            ResourceSpec.required(maxLength, "maxLength");
            ResourceSpec.positive(maxLength, "maxLength");
        }
        ResourceSpec.require(type != Type.JSON_OUTPUT || stages.equals(Set.of(Stage.OUTPUT)),
                "JSON_OUTPUT checks the OUTPUT stage only");
    }

    public static Pattern compile(String pattern) {
        try {
            return Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            throw new InvalidDefinitionException("pattern " + pattern + " is not a valid expression");
        }
    }
}
