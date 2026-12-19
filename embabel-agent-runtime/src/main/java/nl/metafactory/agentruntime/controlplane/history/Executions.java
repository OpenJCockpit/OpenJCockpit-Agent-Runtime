package nl.metafactory.agentruntime.controlplane.history;

import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** The history of every run, in the runtime's database. */
public class Executions implements RunRecorder {

    private static final Logger log = LoggerFactory.getLogger(Executions.class);
    private static final int MAX_TEXT = 64_000;
    /** Longer than a run can take; a run still open after this was lost with its process. */
    private static final Duration LOST_AFTER = Duration.ofHours(2);

    /** {@code input} and {@code output} are only filled in by {@link #get}. */
    public record Execution(String id, String traceId, String tenantId, String agentId, String agentVersion,
                            String principal, String status, String model, int modelCalls, int toolCalls,
                            long inputTokens, long outputTokens, String input, String output, String error,
                            Instant startedAt, Instant finishedAt) {
    }

    public record Event(Instant at, String type, String subject, String detail) {
    }

    public record Detail(Execution execution, List<Event> events) {
    }

    private static final String SUMMARY = "id, trace_id, tenant_id, agent_id, agent_version, principal, status, model,"
            + " model_calls, tool_calls, input_tokens, output_tokens, error, started_at, finished_at";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration retention;

    public Executions(JdbcClient jdbc, Clock clock, Duration retention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retention = retention;
    }

    @Override
    public void started(String runId, String traceId, String tenant, String agentId, String principal, String input) {
        quietly(() -> jdbc.sql("""
                INSERT INTO executions (id, trace_id, tenant_id, agent_id, principal, status, model_calls, tool_calls,
                    input_tokens, output_tokens, input_text, started_at) VALUES (?, ?, ?, ?, ?, 'RUNNING', 0, 0, 0, 0, ?, ?)
                """).params(runId, traceId, cut(known(tenant), 128), cut(agentId, 128), cut(known(principal), 256),
                cut(input, MAX_TEXT), now()).update());
    }

    @Override
    public void resolved(String runId, String agentVersion) {
        quietly(() -> jdbc.sql("UPDATE executions SET agent_version = ? WHERE id = ?")
                .params(cut(agentVersion, 64), runId).update());
    }

    @Override
    public void modelCalled(String runId, String model, int inputTokens, int outputTokens) {
        quietly(() -> jdbc.sql("""
                UPDATE executions SET model = ?, model_calls = model_calls + 1, input_tokens = input_tokens + ?,
                    output_tokens = output_tokens + ? WHERE id = ?
                """).params(cut(model, 256), inputTokens, outputTokens, runId).update());
        event(runId, EventType.MODEL_CALL, model, inputTokens + " + " + outputTokens + " tokens");
    }

    @Override
    public void event(String runId, EventType type, String subject, String detail) {
        quietly(() -> jdbc.sql("INSERT INTO execution_events (execution_id, at, type, subject, detail) VALUES (?, ?, ?, ?, ?)")
                .params(runId, now(), type.name(), cut(subject, 256), cut(detail, 1024)).update());
        if (type == EventType.TOOL_CALL) {
            quietly(() -> jdbc.sql("UPDATE executions SET tool_calls = tool_calls + 1 WHERE id = ?").param(runId).update());
        }
    }

    @Override
    public void completed(String runId, String output) {
        quietly(() -> jdbc.sql("UPDATE executions SET status = 'COMPLETED', output_text = ?, finished_at = ? WHERE id = ?")
                .params(cut(output, MAX_TEXT), now(), runId).update());
    }

    @Override
    public void failed(String runId, String error, boolean keepInput) {
        quietly(() -> jdbc.sql("UPDATE executions SET status = 'FAILED', error = ?, finished_at = ? WHERE id = ?")
                .params(cut(error, 512), now(), runId).update());
        if (!keepInput) {
            quietly(() -> jdbc.sql("UPDATE executions SET input_text = NULL WHERE id = ?").param(runId).update());
        }
    }

    /** The newest 200, of one agent when given. */
    public List<Execution> list(String agentId) {
        maintain();
        return jdbc.sql("SELECT " + SUMMARY + " FROM executions WHERE (CAST(:agent AS VARCHAR) IS NULL OR agent_id = :agent)"
                + " ORDER BY started_at DESC LIMIT 200").param("agent", agentId).query(row(false)).list();
    }

    public Detail get(String id) {
        maintain();
        var execution = jdbc.sql("SELECT * FROM executions WHERE id = ?").param(id).query(row(true)).optional()
                .orElseThrow(() -> ControlPlaneException.notFound("Execution " + id));
        return new Detail(execution, jdbc.sql("SELECT * FROM execution_events WHERE execution_id = ? ORDER BY id").param(id)
                .query((row, i) -> new Event(row.getTimestamp("at").toInstant(), row.getString("type"),
                        row.getString("subject"), row.getString("detail"))).list());
    }

    /** How many runs of the last 24 hours have each status. */
    public Map<String, Integer> lastDay() {
        maintain();
        return jdbc.sql("SELECT status, COUNT(*) AS total FROM executions WHERE started_at > ? GROUP BY status")
                .param(Timestamp.from(clock.instant().minus(Duration.ofDays(1))))
                .query((row, i) -> Map.entry(row.getString("status"), row.getInt("total"))).list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private void maintain() {
        jdbc.sql("DELETE FROM executions WHERE started_at < ?").param(Timestamp.from(clock.instant().minus(retention))).update();
        jdbc.sql("UPDATE executions SET status = 'FAILED', error = 'the runtime stopped during this run', finished_at = ?"
                        + " WHERE status = 'RUNNING' AND started_at < ?")
                .params(now(), Timestamp.from(clock.instant().minus(LOST_AFTER))).update();
    }

    private static RowMapper<Execution> row(boolean text) {
        return (row, i) -> new Execution(row.getString("id"), row.getString("trace_id"), row.getString("tenant_id"),
                row.getString("agent_id"), row.getString("agent_version"), row.getString("principal"),
                row.getString("status"), row.getString("model"), row.getInt("model_calls"), row.getInt("tool_calls"),
                row.getLong("input_tokens"), row.getLong("output_tokens"), text ? row.getString("input_text") : null,
                text ? row.getString("output_text") : null, row.getString("error"),
                row.getTimestamp("started_at").toInstant(),
                Optional.ofNullable(row.getTimestamp("finished_at")).map(Timestamp::toInstant).orElse(null));
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    /** A request without a tenant or user is refused later on, but is part of the history. */
    private static String known(String value) {
        return value == null ? "-" : value;
    }

    private static String cut(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    private static void quietly(Runnable write) {
        try {
            write.run();
        } catch (DataAccessException e) {
            log.error("agent.execution.history.unavailable error={}", e.getClass().getSimpleName());
        }
    }
}
