package nl.metafactory.agentruntime.controlplane.history;

import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder.EventType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HistoryTest {

    @TempDir Path folder;
    private Workbench bench;
    private Executions executions;

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
        executions = bench.executions;
    }

    private void start(String id, String agent) {
        executions.started(id, "trace", "acme", agent, "carol", "question");
    }

    @Test
    void keepsWhatARunDid() {
        start("run-1", "support");
        executions.resolved("run-1", "1.2.0-b1");
        executions.modelCalled("run-1", "gateway/large", 11, 7);
        executions.event("run-1", EventType.TOOL_CALL, "customer.read", null);
        executions.modelCalled("run-1", "gateway/large", 20, 5);
        bench.clock.now = bench.clock.now.plusSeconds(4);
        executions.completed("run-1", "y".repeat(70_000));

        var detail = executions.get("run-1");
        var run = detail.execution();
        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.agentVersion()).isEqualTo("1.2.0-b1");
        assertThat(run.modelCalls()).isEqualTo(2);
        assertThat(run.toolCalls()).isEqualTo(1);
        assertThat(run.inputTokens()).isEqualTo(31);
        assertThat(run.outputTokens()).isEqualTo(12);
        assertThat(run.input()).isEqualTo("question");
        assertThat(run.output()).hasSize(64_000);
        assertThat(Duration.between(run.startedAt(), run.finishedAt())).hasSeconds(4);
        assertThat(detail.events()).extracting(Executions.Event::type)
                .containsExactly("MODEL_CALL", "TOOL_CALL", "MODEL_CALL");
        assertThatThrownBy(() -> executions.get("other")).hasMessageContaining("Execution other");
    }

    @Test
    void listsTheLatestWithoutTheirTextAndCountsADay() {
        start("run-1", "support");
        bench.clock.now = bench.clock.now.plus(Duration.ofHours(25));
        start("run-2", "support");
        executions.completed("run-2", "answer");
        start("run-3", "other");

        assertThat(executions.list(null)).extracting(Executions.Execution::id).containsExactlyInAnyOrder("run-2", "run-3", "run-1");
        assertThat(executions.list("support")).hasSize(2).allSatisfy(run -> {
            assertThat(run.input()).isNull();
            assertThat(run.output()).isNull();
        });
        assertThat(executions.lastDay()).isEqualTo(Map.of("COMPLETED", 1, "RUNNING", 1));
    }

    @Test
    void doesNotKeepTextAGuardrailBlocked() {
        start("run-1", "support");
        executions.failed("run-1", "blocked by a guardrail", false);
        start("run-2", "support");
        executions.failed("run-2", "more than 1 tool calls", true);

        assertThat(executions.get("run-1").execution().input()).isNull();
        assertThat(executions.get("run-2").execution().input()).isEqualTo("question");
        assertThat(executions.get("run-2").execution().error()).isEqualTo("more than 1 tool calls");
    }

    @Test
    void closesLostRunsAndForgetsOldOnes() {
        start("run-1", "support");
        bench.clock.now = bench.clock.now.plus(Duration.ofHours(3));
        assertThat(executions.get("run-1").execution().error()).isEqualTo("the runtime stopped during this run");
        bench.clock.now = bench.clock.now.plus(Duration.ofDays(30));
        assertThat(executions.list(null)).isEmpty();
    }

    @Test
    void aRunGoesOnWithoutItsHistory() {
        executions.started("run-1", "trace", null, "support", null, "question");
        assertThat(executions.get("run-1").execution().principal()).isEqualTo("-");
        assertThatCode(() -> start("run-1", "support")).as("a duplicate id").doesNotThrowAnyException();
        RunRecorder.NONE.started(null, null, null, null, null, null);
        RunRecorder.NONE.resolved(null, null);
        RunRecorder.NONE.modelCalled(null, null, 0, 0);
        RunRecorder.NONE.event(null, null, null, null);
        RunRecorder.NONE.completed(null, null);
        RunRecorder.NONE.failed(null, null, true);
    }
}
