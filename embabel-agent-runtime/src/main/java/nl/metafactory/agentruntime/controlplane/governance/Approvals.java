package nl.metafactory.agentruntime.controlplane.governance;

import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.agentruntime.definition.runtime.RunContext;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tool calls that wait for a person. The run waits; the decision may come in through any instance of the runtime. */
public class Approvals {

    public enum Status { PENDING, APPROVED, REJECTED, EXPIRED }

    public record Approval(String id, String executionId, String tenantId, String agentId, String requestedBy,
                           String toolId, String toolInput, String policyId, String reason, Status status,
                           Instant createdAt, Instant expiresAt, String decidedBy, Instant decidedAt, String comment) {
    }

    private static final RowMapper<Approval> ROW = (row, i) -> new Approval(row.getString("id"),
            row.getString("execution_id"), row.getString("tenant_id"), row.getString("agent_id"),
            row.getString("requested_by"), row.getString("tool_id"), row.getString("tool_input"),
            row.getString("policy_id"), row.getString("reason"), Status.valueOf(row.getString("status")),
            row.getTimestamp("created_at").toInstant(), row.getTimestamp("expires_at").toInstant(),
            row.getString("decided_by"),
            Optional.ofNullable(row.getTimestamp("decided_at")).map(Timestamp::toInstant).orElse(null),
            row.getString("comment"));

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration pollInterval;

    public Approvals(JdbcClient jdbc, Clock clock, Duration pollInterval) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.pollInterval = pollInterval;
    }

    /** Asks for approval and waits until it is decided, it expires, or the run is cancelled. */
    public Status request(RunContext run, String toolId, String input, BoundPolicies.Decision policy) {
        String id = UUID.randomUUID().toString();
        Instant now = clock.instant();
        jdbc.sql("""
                INSERT INTO approval_requests (id, execution_id, tenant_id, agent_id, requested_by, tool_id, tool_input,
                    policy_id, reason, status, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)
                """).params(id, run.runId(), run.tenantId(), run.agentId(), run.principal(), toolId,
                input == null ? "" : input, policy.policyId(), policy.reason(), Timestamp.from(now),
                Timestamp.from(now.plusSeconds(policy.approvalTimeoutSeconds()))).update();
        while (true) {
            expire();
            Status status = find(id).status();
            if (status != Status.PENDING) {
                return status;
            }
            if (run.cancellation().isCancelled() || !sleep()) {
                jdbc.sql("UPDATE approval_requests SET status = 'EXPIRED' WHERE id = ? AND status = 'PENDING'")
                        .param(id).update();
            }
        }
    }

    private boolean sleep() {
        try {
            Thread.sleep(pollInterval);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void expire() {
        jdbc.sql("UPDATE approval_requests SET status = 'EXPIRED' WHERE status = 'PENDING' AND expires_at <= ?")
                .param(Timestamp.from(clock.instant())).update();
    }

    /** Pending ones first, then the latest. */
    public List<Approval> list() {
        expire();
        return jdbc.sql("""
                SELECT * FROM approval_requests
                ORDER BY CASE WHEN status = 'PENDING' THEN 0 ELSE 1 END, created_at DESC LIMIT 200
                """).query(ROW).list();
    }

    public int pending() {
        expire();
        return jdbc.sql("SELECT COUNT(*) FROM approval_requests WHERE status = 'PENDING'").query(Integer.class).single();
    }

    public Approval decide(String id, boolean approve, String principal, String comment) {
        expire();
        int updated = jdbc.sql("""
                UPDATE approval_requests SET status = ?, decided_by = ?, decided_at = ?, comment = ?
                WHERE id = ? AND status = 'PENDING'
                """).params((approve ? Status.APPROVED : Status.REJECTED).name(), principal,
                Timestamp.from(clock.instant()), comment, id).update();
        var approval = find(id);
        if (updated == 0) {
            throw ControlPlaneException.conflict("APPROVAL_CLOSED", "This request is already " + approval.status());
        }
        return approval;
    }

    private Approval find(String id) {
        return jdbc.sql("SELECT * FROM approval_requests WHERE id = ?").param(id).query(ROW).optional()
                .orElseThrow(() -> ControlPlaneException.notFound("Approval request " + id));
    }
}
