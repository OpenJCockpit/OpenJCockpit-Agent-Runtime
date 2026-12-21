package nl.metafactory.agentruntime.controlplane.governance;

import com.embabel.agent.api.validation.guardrails.AssistantMessageGuardRail;
import com.embabel.agent.api.validation.guardrails.GuardRail;
import com.embabel.agent.api.validation.guardrails.UserInputGuardRail;
import com.embabel.agent.core.Blackboard;
import com.embabel.common.core.thinking.ThinkingResponse;
import com.embabel.common.core.validation.ValidationError;
import com.embabel.common.core.validation.ValidationResult;
import com.embabel.common.core.validation.ValidationSeverity;
import com.google.re2j.Pattern;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec.Stage;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailExecutor;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailScope;
import nl.metafactory.agentruntime.definition.guardrail.PiiDetector;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** A guardrail defined in the control plane, for the model (through Embabel) and for tools. */
public final class ConfiguredGuardrail implements GuardrailExecutor {

    /** Private keys, cloud and provider keys, tokens and passwords in assignments. */
    private static final List<Pattern> SECRETS = List.of(
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
            Pattern.compile("\\b(AKIA|ASIA)[0-9A-Z]{16}\\b"),
            Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{36,}\\b"),
            Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{22,}\\b"),
            Pattern.compile("\\bsk-[A-Za-z0-9_-]{20,}"),
            Pattern.compile("\\bAIza[0-9A-Za-z_-]{35}"),
            Pattern.compile("\\bxox[abprs]-[A-Za-z0-9-]{10,}"),
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"));

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String id;
    private final GuardrailSpec spec;
    private final List<Pattern> denied;

    public ConfiguredGuardrail(String id, GuardrailSpec spec) {
        this.id = id;
        this.spec = spec;
        this.denied = spec.patterns().stream().map(GuardrailSpec::compile).toList();
    }

    /** What is wrong with the text at this stage. Never quotes the text. */
    public Optional<String> check(Stage stage, String text) {
        return spec.stages().contains(stage) ? problem(text == null ? "" : text) : Optional.empty();
    }

    private Optional<String> problem(String text) {
        return switch (spec.type()) {
            case PII -> Optional.of(PiiDetector.detect(text)).filter(kinds -> !kinds.isEmpty())
                    .map(kinds -> "contains " + String.join(", ", kinds));
            case SECRET_LEAKAGE -> matches(SECRETS, text) ? Optional.of("contains a credential") : Optional.empty();
            case DENY_PATTERNS -> matches(denied, text) ? Optional.of("contains a forbidden pattern") : Optional.empty();
            case MAX_LENGTH -> text.length() > spec.maxLength()
                    ? Optional.of("is longer than " + spec.maxLength() + " characters") : Optional.empty();
            case JSON_OUTPUT -> jsonProblem(text);
        };
    }

    private static boolean matches(List<Pattern> patterns, String text) {
        return patterns.stream().anyMatch(pattern -> pattern.matcher(text).find());
    }

    private Optional<String> jsonProblem(String text) {
        JsonNode value;
        try {
            value = JSON.readTree(text);
        } catch (JacksonException e) {
            return Optional.of("is not valid JSON");
        }
        if (value.isMissingNode()) {
            return Optional.of("is not valid JSON");
        }
        return spec.requiredFields().stream().filter(field -> !value.has(field)).findFirst()
                .map(field -> "misses the field " + field);
    }

    @Override
    public String guardrailId() {
        return id;
    }

    @Override
    public String executorName() {
        return "control-plane:" + spec.type();
    }

    @Override
    public Set<GuardrailScope> scopes() {
        var scopes = EnumSet.noneOf(GuardrailScope.class);
        for (Stage stage : spec.stages()) {
            scopes.add(switch (stage) {
                case INPUT -> GuardrailScope.LLM_INPUT;
                case OUTPUT -> GuardrailScope.LLM_OUTPUT;
                case TOOL_INPUT, TOOL_OUTPUT -> GuardrailScope.TOOL_CALL;
            });
        }
        return scopes;
    }

    @Override
    public boolean operational() {
        return true;
    }

    @Override
    public List<GuardRail> embabelGuardRails() {
        var rails = new ArrayList<GuardRail>();
        if (spec.stages().contains(Stage.INPUT)) {
            rails.add(new Input(this));
        }
        if (spec.stages().contains(Stage.OUTPUT)) {
            rails.add(new Output(this));
        }
        return rails;
    }

    private ValidationResult validate(Stage stage, String text) {
        return check(stage, text).map(problem -> new ValidationResult(false, List.of(
                        new ValidationError(id, "the text " + problem, ValidationSeverity.CRITICAL))))
                .orElseGet(() -> new ValidationResult(true, List.of()));
    }

    private record Input(ConfiguredGuardrail guardrail) implements UserInputGuardRail {
        @Override
        public String getName() {
            return guardrail.id + ":input";
        }

        @Override
        public String getDescription() {
            return guardrail.executorName();
        }

        @Override
        public ValidationResult validate(String input, Blackboard blackboard) {
            return guardrail.validate(Stage.INPUT, input);
        }
    }

    private record Output(ConfiguredGuardrail guardrail) implements AssistantMessageGuardRail {
        @Override
        public String getName() {
            return guardrail.id + ":output";
        }

        @Override
        public String getDescription() {
            return guardrail.executorName();
        }

        @Override
        public ValidationResult validate(String output, Blackboard blackboard) {
            return guardrail.validate(Stage.OUTPUT, output);
        }

        @Override
        public ValidationResult validate(ThinkingResponse<?> response, Blackboard blackboard) {
            return guardrail.validate(Stage.OUTPUT, String.valueOf(response.getResult()));
        }
    }
}
