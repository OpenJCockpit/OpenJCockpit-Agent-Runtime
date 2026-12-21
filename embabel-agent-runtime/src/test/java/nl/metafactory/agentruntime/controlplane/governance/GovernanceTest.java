package nl.metafactory.agentruntime.controlplane.governance;

import com.embabel.agent.api.tool.Tool;
import com.embabel.agent.api.validation.guardrails.AssistantMessageGuardRail;
import com.embabel.agent.api.validation.guardrails.UserInputGuardRail;
import com.embabel.common.core.thinking.ThinkingResponse;
import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.controlplane.governance.Approvals.Status;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.controlplane.llm.RunLimits;
import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec.Stage;
import nl.metafactory.agentruntime.controlplane.spec.GuardrailSpec.Type;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec.Effect;
import nl.metafactory.agentruntime.controlplane.spec.PolicySpec.Rule;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailScope;
import nl.metafactory.agentruntime.definition.runtime.RunCancellation;
import nl.metafactory.agentruntime.definition.runtime.RunContext;
import nl.metafactory.agentruntime.definition.runtime.ToolCallAuthorizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class GovernanceTest {

    @TempDir Path folder;
    private Workbench bench;
    private final RunCancellation cancellation = new RunCancellation();
    private final List<String> events = new ArrayList<>();
    private final RunRecorder recorder = new RunRecorder() {
        @Override
        public void event(String runId, EventType type, String subject, String detail) {
            events.add(type + " " + detail);
        }
    };

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
    }

    private RunContext run() {
        return new RunContext("run-1", "trace-1", "acme", "support", "1", "hash", "carol", null, cancellation);
    }

    private static GuardrailSpec spec(Type type, Stage... stages) {
        return new GuardrailSpec(type, Set.of(stages), List.of("(?i)forbidden"), 10, List.of("answer"));
    }

    private static PolicySpec policy(Effect effect, String tool) {
        return new PolicySpec(false, List.of(new Rule(List.of(tool), effect, "because")), 60);
    }

    private ManagedToolGate gate(Map<String, PolicySpec> policies, ToolCallAuthorizer external, GuardrailSpec... guardrails) {
        return new ManagedToolGate(new BoundPolicies(policies),
                java.util.Arrays.stream(guardrails).map(spec -> new ConfiguredGuardrail("g", spec)).toList(),
                new RunLimits(5, 2, cancellation), bench.approvals, external);
    }

    @Test
    void guardrailsFindWhatTheyLookForAndNeverQuoteIt() {
        var text = new ConfiguredGuardrail("g", spec(Type.DENY_PATTERNS, Stage.INPUT));
        assertThat(text.check(Stage.INPUT, "this is Forbidden")).contains("contains a forbidden pattern");
        assertThat(text.check(Stage.INPUT, null)).isEmpty();
        assertThat(text.check(Stage.OUTPUT, "forbidden")).as("another stage").isEmpty();
        assertThat(new ConfiguredGuardrail("g", spec(Type.PII, Stage.INPUT)).check(Stage.INPUT, "NL91 ABNA 0417 1643 00"))
                .contains("contains iban");
        var secrets = new ConfiguredGuardrail("g", spec(Type.SECRET_LEAKAGE, Stage.TOOL_OUTPUT));
        assertThat(secrets.check(Stage.TOOL_OUTPUT, "use sk-abcdefghijklmnopqrstuvwx")).contains("contains a credential");
        assertThat(secrets.check(Stage.TOOL_OUTPUT, "nothing")).isEmpty();
        var length = new ConfiguredGuardrail("g", spec(Type.MAX_LENGTH, Stage.INPUT));
        assertThat(length.check(Stage.INPUT, "x".repeat(11))).contains("is longer than 10 characters");
        assertThat(length.check(Stage.INPUT, "x".repeat(10))).isEmpty();
        var json = new ConfiguredGuardrail("g", spec(Type.JSON_OUTPUT, Stage.OUTPUT));
        assertThat(json.check(Stage.OUTPUT, "{\"answer\":1}")).isEmpty();
        assertThat(json.check(Stage.OUTPUT, "{}")).contains("misses the field answer");
        assertThat(json.check(Stage.OUTPUT, "Sure! {")).contains("is not valid JSON");
        assertThat(new ConfiguredGuardrail("g", new GuardrailSpec(Type.JSON_OUTPUT, Set.of(Stage.OUTPUT), null, null, null))
                .check(Stage.OUTPUT, "")).contains("is not valid JSON");
    }

    @Test
    void aGuardrailChecksTheModelThroughEmbabel() {
        var all = new ConfiguredGuardrail("g", spec(Type.DENY_PATTERNS, Stage.values()));
        assertThat(all.scopes()).containsExactlyInAnyOrder(GuardrailScope.LLM_INPUT, GuardrailScope.LLM_OUTPUT, GuardrailScope.TOOL_CALL);
        assertThat(all.operational()).isTrue();
        assertThat(all.guardrailId()).isEqualTo("g");
        var rails = all.embabelGuardRails();
        assertThat(rails).extracting(rail -> rail.getName() + " " + rail.getDescription())
                .containsExactly("g:input control-plane:DENY_PATTERNS", "g:output control-plane:DENY_PATTERNS");
        var input = (UserInputGuardRail) rails.getFirst();
        var output = (AssistantMessageGuardRail) rails.getLast();
        assertThat(input.validate("fine", null).isValid()).isTrue();
        assertThat(input.validate("forbidden", null).isValid()).isFalse();
        assertThat(output.validate("forbidden", null).getErrors()).singleElement()
                .satisfies(error -> assertThat(error.getMessage()).isEqualTo("the text contains a forbidden pattern"));
        assertThat(output.validate(new ThinkingResponse<>("forbidden", List.of()), null).isValid()).isFalse();
        assertThat(new ConfiguredGuardrail("g", spec(Type.PII, Stage.TOOL_INPUT)).embabelGuardRails()).isEmpty();
    }

    @Test
    void theStrictestRuleWinsAndSilenceIsARefusal() {
        var policies = new BoundPolicies(Map.of("a", policy(Effect.ALLOW, "git.*"), "b", policy(Effect.DENY, "git.write"),
                "c", policy(Effect.REQUIRE_APPROVAL, "*")));
        assertThat(policies.decide("git.write").effect()).isEqualTo(Effect.DENY);
        assertThat(policies.decide("git.read").effect()).isEqualTo(Effect.REQUIRE_APPROVAL);
        assertThat(new BoundPolicies(Map.of()).decide("git.read").effect()).isEqualTo(Effect.DENY);
        assertThat(new Rule(List.of("git.read"), Effect.ALLOW, null).matches("gitxread")).as("no expression").isFalse();
        assertThat(policy(Effect.ALLOW, "a").approvalTimeout()).isEqualTo(60);
        assertThat(new PolicySpec(false, null, null).approvalTimeout()).isEqualTo(900);
    }

    @Test
    void everyToolCallPassesLimitGuardrailPolicyAndExternalDecision() {
        var allow = Map.of("a", policy(Effect.ALLOW, "git.*"));
        assertThat(gate(allow, null).authorize(run(), "git.read").allowed()).isTrue();
        assertThat(gate(allow, null).authorize(run(), "mail.send").reason()).isEqualTo("no policy allows this tool");
        assertThat(gate(Map.of("no", policy(Effect.DENY, "*")), null).authorize(run(), "git.read").reason()).isEqualTo("policy no");
        assertThat(gate(allow, null, spec(Type.DENY_PATTERNS, Stage.TOOL_INPUT)).authorize(run(), "git.read", "forbidden", recorder)
                .reason()).isEqualTo("guardrail: the input contains a forbidden pattern");
        assertThat(gate(allow, (r, t) -> ToolCallAuthorizer.Decision.deny("opa")).authorize(run(), "git.read").reason())
                .isEqualTo("opa");
        assertThat(gate(allow, (r, t) -> ToolCallAuthorizer.Decision.allow()).authorize(run(), "git.read").allowed()).isTrue();
        var limited = gate(allow, null);
        limited.authorize(run(), "git.read");
        limited.authorize(run(), "git.read");
        assertThat(limited.authorize(run(), "git.read").reason()).isEqualTo("the run used up its tool calls");
    }

    @Test
    void blocksAResultBeforeTheModelSeesIt() {
        var gate = gate(Map.of(), null, spec(Type.DENY_PATTERNS, Stage.TOOL_OUTPUT));
        var fine = Tool.Result.text("fine");
        assertThat(gate.inspect(fine)).isSameAs(fine);
        for (var blocked : List.of(Tool.Result.text("forbidden"), Tool.Result.error("forbidden"),
                Tool.Result.withArtifact("forbidden", "x"))) {
            assertThat(((Tool.Result.Error) gate.inspect(blocked)).getMessage())
                    .isEqualTo("the result was blocked: it contains a forbidden pattern");
        }
        ToolCallAuthorizer plain = (r, t) -> ToolCallAuthorizer.Decision.allow();
        assertThat(plain.inspect(fine)).isSameAs(fine);
    }

    private CompletableFuture<ToolCallAuthorizer.Decision> ask() {
        var gate = gate(Map.of("ask", policy(Effect.REQUIRE_APPROVAL, "mail.*")), null);
        var answer = CompletableFuture.supplyAsync(() -> gate.authorize(run(), "mail.send", "{\"to\":\"x\"}", recorder));
        org.awaitility.Awaitility.await().until(() -> bench.approvals.pending() == 1);
        return answer;
    }

    @Test
    void aPersonDecidesAndTheRunWaits() {
        var answer = ask();
        var request = bench.approvals.list().getFirst();
        assertThat(request.toolInput()).isEqualTo("{\"to\":\"x\"}");
        assertThat(request.requestedBy()).isEqualTo("carol");
        assertThat(request.reason()).isEqualTo("because");

        var decided = bench.approvals.decide(request.id(), true, "dave", "ok");

        assertThat(answer.join().allowed()).isTrue();
        assertThat(decided.decidedBy()).isEqualTo("dave");
        assertThat(decided.decidedAt()).isEqualTo(bench.clock.now);
        assertThat(events).containsExactly("APPROVAL requested by policy ask", "APPROVAL APPROVED");
        assertThat(catchThrowableOfType(ControlPlaneException.class, () -> bench.approvals.decide(request.id(), false, "eve", null))
                .code()).isEqualTo("APPROVAL_CLOSED");
        assertThatThrownBy(() -> bench.approvals.decide("unknown", true, "eve", null)).hasMessageContaining("unknown");
    }

    @Test
    void aRejectedExpiredOrCancelledRequestRefusesTheCall() {
        var rejected = ask();
        bench.approvals.decide(bench.approvals.list().getFirst().id(), false, "dave", null);
        assertThat(rejected.join().reason()).isEqualTo("approval REJECTED");

        var late = ask();
        bench.clock.now = bench.clock.now.plusSeconds(61);
        assertThat(late.join().reason()).isEqualTo("approval EXPIRED");

        var ended = ask();
        cancellation.cancel();
        assertThat(ended.join().reason()).isEqualTo("approval EXPIRED");
    }

    @Test
    void anInterruptedRunStopsWaiting() throws Exception {
        var status = new CompletableFuture<Status>();
        var worker = Thread.ofVirtual().start(() -> status.complete(bench.approvals.request(run(), "mail.send", null,
                new BoundPolicies.Decision(Effect.REQUIRE_APPROVAL, "ask", null, 60))));
        org.awaitility.Awaitility.await().until(() -> bench.approvals.pending() == 1);
        worker.interrupt();
        assertThat(status.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(Status.EXPIRED);
    }
}
