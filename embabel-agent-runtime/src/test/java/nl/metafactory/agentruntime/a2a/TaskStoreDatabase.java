package nl.metafactory.agentruntime.a2a;

import nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties;
import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

/**
 * A fresh database migrated with the runtime's real Flyway scripts, one per test: H2 (PostgreSQL mode) by default, or
 * a fresh schema in a real Postgres when {@code A2A_TASK_STORE_TEST_PG_URL} (plus {@code _USER}/{@code _PASSWORD}) is
 * set, e.g. against a throwaway {@code postgres} container.
 */
public final class TaskStoreDatabase {

    public final JdbcClient jdbc;
    public final javax.sql.DataSource dataSource;

    public TaskStoreDatabase() {
        String pg = System.getenv("A2A_TASK_STORE_TEST_PG_URL");
        javax.sql.DataSource ds;
        if (pg == null || pg.isBlank()) {
            var h2 = new JdbcDataSource();
            h2.setURL("jdbc:h2:mem:a2a-" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
            ds = h2;
            Flyway.configure().dataSource(ds).load().migrate();
        } else {
            String schema = "t_" + UUID.randomUUID().toString().replace("-", "");
            ds = new org.springframework.jdbc.datasource.DriverManagerDataSource(pg + "?currentSchema=" + schema,
                    System.getenv("A2A_TASK_STORE_TEST_PG_USER"), System.getenv("A2A_TASK_STORE_TEST_PG_PASSWORD"));
            Flyway.configure().dataSource(ds).schemas(schema).createSchemas(true).load().migrate();
        }
        dataSource = ds;
        jdbc = JdbcClient.create(ds);
    }

    static AgentDefinitionProperties.A2a.Tasks config(int maxActive) {
        var tasks = new AgentDefinitionProperties.A2a.Tasks();
        tasks.setMaxActive(maxActive);
        tasks.setPollInterval(Duration.ofMillis(50));
        tasks.setCancelWait(Duration.ofMillis(300));
        tasks.setShutdownGrace(Duration.ofMillis(500));
        return tasks;
    }

    /** A store accepting tasks, without the background maintenance schedule (tests call tick/sweep). */
    A2ATaskStore store(AgentDefinitionProperties.A2a.Tasks config, ExecutorService executor, Clock clock) {
        var store = new A2ATaskStore(jdbc, config, executor, clock);
        store.acceptTasks();
        return store;
    }
}
