package nl.metafactory.agentruntime.controlplane.history;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/** Who changed or decided what. A change that cannot be recorded fails. */
public class AuditLog {

    private static final Logger AUDIT = LoggerFactory.getLogger("openjcockpit.audit");

    public record Entry(Instant at, String principal, String action, String resourceKind, String resourceId,
                        String detail) {
    }

    private final JdbcClient jdbc;
    private final Clock clock;

    public AuditLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void record(String principal, String action, String kind, String id, String detail) {
        AUDIT.info("AUDIT {} principal={} kind={} id={}", action, principal, kind, id);
        jdbc.sql("INSERT INTO audit_log (at, principal, action, resource_kind, resource_id, detail) VALUES (?, ?, ?, ?, ?, ?)")
                .params(Timestamp.from(clock.instant()), principal, action, kind, id, detail).update();
    }

    /** The newest 200. */
    public List<Entry> list() {
        return jdbc.sql("SELECT * FROM audit_log ORDER BY id DESC LIMIT 200").query((row, i) -> new Entry(
                row.getTimestamp("at").toInstant(), row.getString("principal"), row.getString("action"),
                row.getString("resource_kind"), row.getString("resource_id"), row.getString("detail"))).list();
    }
}
