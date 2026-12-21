package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.common.agentdefinition.MarkdownFrontmatter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The versions of each agent. A snapshot never changes; only its status does. */
public class AgentVersions {

    public enum Status {
        DRAFT, VALIDATED, PUBLISHED, ACTIVE, DEPRECATED, ARCHIVED;

        private static final java.util.Map<Status, Set<Status>> FROM = java.util.Map.of(
                VALIDATED, Set.of(DRAFT),
                PUBLISHED, Set.of(VALIDATED),
                ACTIVE, Set.of(PUBLISHED, DEPRECATED),
                DEPRECATED, Set.of(ACTIVE),
                ARCHIVED, Set.of(DRAFT, VALIDATED, PUBLISHED, DEPRECATED));

        boolean canFollow(Status current) {
            return FROM.getOrDefault(this, Set.of()).contains(current);
        }
    }

    public record Version(String agentId, int version, Status status, String contentHash, String note,
                          String createdBy, Instant createdAt, Instant activatedAt) {
    }

    private static final String COLUMNS =
            "agent_id, version, status, content_hash, note, created_by, created_at, activated_at";

    private static final RowMapper<Version> ROW = (row, i) -> new Version(row.getString("agent_id"),
            row.getInt("version"), Status.valueOf(row.getString("status")), row.getString("content_hash"),
            row.getString("note"), row.getString("created_by"), row.getTimestamp("created_at").toInstant(),
            Optional.ofNullable(row.getTimestamp("activated_at")).map(Timestamp::toInstant).orElse(null));

    private final JdbcClient jdbc;
    private final TransactionOperations transaction;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    public AgentVersions(JdbcClient jdbc, TransactionOperations transaction, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
    }

    public Version create(AgentSnapshot snapshot, String note, String principal) {
        String id = snapshot.binding().id();
        String content = json.writeValueAsString(snapshot);
        return transaction.execute(status -> {
            int next = 1 + jdbc.sql("SELECT COALESCE(MAX(version), 0) FROM agent_versions WHERE agent_id = ?")
                    .param(id).query(Integer.class).single();
            // two at once: the primary key refuses the second
            jdbc.sql("""
                    INSERT INTO agent_versions (agent_id, version, status, snapshot, content_hash, note, created_by,
                        created_at) VALUES (?, ?, 'DRAFT', ?, ?, ?, ?, ?)
                    """).params(id, next, content, MarkdownFrontmatter.sha256(content), note, principal,
                    Timestamp.from(clock.instant())).update();
            return get(id, next);
        });
    }

    /** Activating makes the version that was active deprecated, in one step. */
    public Version move(String agentId, int version, Status target) {
        return transaction.execute(status -> {
            var current = jdbc.sql("SELECT " + COLUMNS + " FROM agent_versions WHERE agent_id = ? FOR UPDATE")
                    .param(agentId).query(ROW).list().stream().filter(row -> row.version() == version).findFirst()
                    .orElseThrow(() -> missing(agentId, version));
            if (!target.canFollow(current.status())) {
                throw ControlPlaneException.conflict("VERSION_STATE", "A version that is " + current.status()
                        + " cannot become " + target);
            }
            if (target == Status.ACTIVE) {
                jdbc.sql("UPDATE agent_versions SET status = 'DEPRECATED' WHERE agent_id = ? AND status = 'ACTIVE'")
                        .param(agentId).update();
                jdbc.sql("UPDATE agent_versions SET activated_at = ? WHERE agent_id = ? AND version = ?")
                        .params(Timestamp.from(clock.instant()), agentId, version).update();
            }
            jdbc.sql("UPDATE agent_versions SET status = ? WHERE agent_id = ? AND version = ?")
                    .params(target.name(), agentId, version).update();
            return get(agentId, version);
        });
    }

    public Version get(String agentId, int version) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM agent_versions WHERE agent_id = ? AND version = ?")
                .params(agentId, version).query(ROW).optional().orElseThrow(() -> missing(agentId, version));
    }

    /** Newest first. */
    public List<Version> list(String agentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM agent_versions WHERE agent_id = ? ORDER BY version DESC")
                .param(agentId).query(ROW).list();
    }

    public List<Version> active() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM agent_versions WHERE status = 'ACTIVE' ORDER BY agent_id")
                .query(ROW).list();
    }

    public Optional<Version> active(String agentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM agent_versions WHERE agent_id = ? AND status = 'ACTIVE'")
                .param(agentId).query(ROW).optional();
    }

    public AgentSnapshot snapshot(Version version) {
        return json.readValue(jdbc.sql("SELECT snapshot FROM agent_versions WHERE agent_id = ? AND version = ?")
                .params(version.agentId(), version.version()).query(String.class).single(), AgentSnapshot.class);
    }

    private static ControlPlaneException missing(String agentId, int version) {
        return ControlPlaneException.notFound("Version " + version + " of agent " + agentId);
    }
}
