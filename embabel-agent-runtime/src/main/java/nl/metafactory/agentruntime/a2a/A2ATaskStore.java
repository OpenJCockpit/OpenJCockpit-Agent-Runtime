package nl.metafactory.agentruntime.a2a;

import nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties;
import nl.metafactory.agentruntime.definition.runtime.ConfiguredDefinitionAgent;
import nl.metafactory.agentruntime.definition.runtime.RunCancellation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * A2A tasks of non-blocking {@code message/send}, kept in the runtime's database (table {@code a2a_tasks}). The run
 * executes on a virtual thread of the instance that accepted it; any instance answers {@code tasks/get} and accepts
 * {@code tasks/cancel}. A task is visible only to the tenant and caller identity that created it, and only through the
 * agent it was sent to; any other lookup is "not found".
 *
 * <p>Liveness: the executing instance refreshes {@code heartbeat_at} of its active tasks every
 * {@code a2a.tasks.poll-interval}; a task without heartbeat for {@code a2a.tasks.lease-timeout} is failed with reason
 * {@code RUNTIME_STOPPED} by whichever instance sweeps first (also the restarted instance itself).
 *
 * <p>Stopping: a cancel is recorded as {@code stopping_reason = CANCEL_REQUESTED}. The executing instance interrupts
 * the run at once when the request arrives there, otherwise within one poll interval, and the run can invoke no
 * further tool. Until the run has really stopped the task stays {@code working} with that stopping reason, so a
 * caller can show it is winding down. After {@code a2a.tasks.cancel-timeout} it is reported canceled regardless.
 * On shutdown, active tasks get {@code stopping_reason = RUNTIME_SHUTDOWN} and {@code a2a.tasks.shutdown-grace} to
 * finish; what is still running then is interrupted and failed.
 */
@Component
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.a2a.enabled", havingValue = "true")
public class A2ATaskStore implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(A2ATaskStore.class);

    public static final String CANCEL_REQUESTED = "CANCEL_REQUESTED";
    public static final String RUNTIME_SHUTDOWN = "RUNTIME_SHUTDOWN";
    public static final String RUNTIME_STOPPED = "RUNTIME_STOPPED";

    private static final String ACTIVE = "('submitted','working')";
    private static final String TERMINAL = "('completed','failed','canceled')";
    private static final int SWEEP_EVERY_TICKS = 10;
    private static final Duration CANCEL_POLL = Duration.ofMillis(100);

    public enum State {
        SUBMITTED("submitted"), WORKING("working"), COMPLETED("completed"), FAILED("failed"), CANCELED("canceled");

        private final String wire;

        State(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }

        public boolean terminal() {
            return this == COMPLETED || this == FAILED || this == CANCELED;
        }

        static State of(String wire) {
            return valueOf(wire.toUpperCase(java.util.Locale.ROOT));
        }
    }

    /** The task's owner: the tenant and the calling identity (token subject, else client id). */
    public record Owner(String tenantId, String subject) {
        public Owner {
            Objects.requireNonNull(tenantId, "tenantId");
            Objects.requireNonNull(subject, "subject");
        }
    }

    /** Why a run failed, safe to return to the caller (no exception details). */
    public record Failure(int code, String message, String reason) {
    }

    /**
     * A task at one moment. {@code stoppingReason} is set while an active task is asked to stop
     * ({@link #CANCEL_REQUESTED} or {@link #RUNTIME_SHUTDOWN}).
     */
    public record Snapshot(String id, String contextId, String agentId, State state, String stoppingReason,
                           Instant stopRequestedAt, Instant updatedAt, ConfiguredDefinitionAgent.Response response,
                           Failure failure) {

        public boolean stopping() {
            return !state.terminal() && stoppingReason != null;
        }
    }

    public sealed interface CancelOutcome {
        /** The cancel was accepted: the task is canceled, or still {@link Snapshot#stopping() stopping}. */
        record Accepted(Snapshot task) implements CancelOutcome {
        }

        record NotCancelable(Snapshot task) implements CancelOutcome {
        }

        record NotFound() implements CancelOutcome {
        }
    }

    /** A run executing on this instance. */
    private static final class LocalRun {
        final RunCancellation cancellation = new RunCancellation();
        volatile Future<?> future;

        void stop() {
            if (!cancellation.isCancelled()) {
                cancellation.cancel();
            }
            Future<?> f = future;
            if (f != null) {
                f.cancel(true);
            }
        }
    }

    private final JdbcClient jdbc;
    private final ExecutorService executor;
    private final Clock clock;
    private final AgentDefinitionProperties.A2a.Tasks config;
    private final String instanceId = UUID.randomUUID().toString();
    private final Map<String, LocalRun> local = new ConcurrentHashMap<>();
    private volatile ScheduledExecutorService maintenance;
    private volatile boolean running;
    private long ticks;

    @Autowired
    public A2ATaskStore(JdbcClient jdbc, AgentDefinitionProperties properties) {
        this(jdbc, properties.getA2a().getTasks(),
                Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("a2a-task-", 0).factory()),
                Clock.systemUTC());
    }

    A2ATaskStore(JdbcClient jdbc, AgentDefinitionProperties.A2a.Tasks config, ExecutorService executor, Clock clock) {
        this.jdbc = jdbc;
        this.config = config;
        this.executor = executor;
        this.clock = clock;
    }

    /** Runs executing on this instance right now. */
    int activeLocal() {
        return local.size();
    }

    /** Accept submissions; {@link #start()} also starts the maintenance schedule. */
    void acceptTasks() {
        running = true;
    }

    /**
     * Accepts a run as a task and starts it. Empty when this instance already runs {@code a2a.tasks.max-active}
     * tasks or is shutting down.
     *
     * @param work     the run; receives the task's cancellation, which it must honour
     * @param classify maps a failed run to a caller-safe {@link Failure}
     */
    public Optional<Snapshot> submit(Owner owner, String agentId, String contextId,
                                     Function<RunCancellation, ConfiguredDefinitionAgent.Response> work,
                                     Function<RuntimeException, Failure> classify) {
        String id = UUID.randomUUID().toString();
        var run = new LocalRun();
        synchronized (local) {
            if (!running || local.size() >= config.getMaxActive()) {
                log.warn("a2a.task.rejected agentId={} reason={} active={}", agentId,
                        running ? "too-many-active" : "shutting-down", local.size());
                return Optional.empty();
            }
            local.put(id, run);
        }
        OffsetDateTime now = now();
        try {
            jdbc.sql("""
                        INSERT INTO a2a_tasks (id, tenant_id, owner_subject, agent_id, context_id, state, instance_id,
                                               heartbeat_at, created_at, updated_at)
                        VALUES (:id, :tenant, :subject, :agent, :context, 'submitted', :instance, :now, :now, :now)""")
                .param("id", id).param("tenant", owner.tenantId()).param("subject", owner.subject())
                .param("agent", agentId).param("context", contextId == null ? UUID.randomUUID().toString() : contextId)
                .param("instance", instanceId).param("now", now)
                .update();
        } catch (RuntimeException e) {
            local.remove(id);
            throw e;
        }
        run.future = executor.submit(() -> execute(id, run, work, classify));
        log.info("a2a.task.submitted taskId={} agentId={}", id, agentId);
        return Optional.of(find(id).orElseThrow());
    }

    private void execute(String id, LocalRun run, Function<RunCancellation, ConfiguredDefinitionAgent.Response> work,
                         Function<RuntimeException, Failure> classify) {
        try {
            int started = jdbc.sql("UPDATE a2a_tasks SET state = 'working', updated_at = :now "
                            + "WHERE id = :id AND state = 'submitted' AND stopping_reason IS NULL")
                    .param("now", now()).param("id", id).update();
            if (started == 0) {
                finishCanceled(id); // cancelled before the run started
                return;
            }
            ConfiguredDefinitionAgent.Response response;
            try {
                response = work.apply(run.cancellation);
            } catch (Exception e) {
                // Exception, not RuntimeException: Kotlin code (Embabel) can throw checked exceptions undeclared,
                // e.g. the InterruptedException of an interrupted model call
                if (run.cancellation.isCancelled()) {
                    stopped(id);
                } else {
                    fail(id, classify.apply(e instanceof RuntimeException re ? re : new IllegalStateException(e)));
                }
                return;
            }
            complete(id, response);
        } catch (Error e) {
            fail(id, new Failure(A2AProtocol.INTERNAL_ERROR, "Internal error", null));
            throw e;
        } finally {
            local.remove(id);
        }
    }

    /** Completes a task unless a cancel was requested meanwhile (then it is canceled; the result is dropped). */
    private void complete(String id, ConfiguredDefinitionAgent.Response r) {
        int done = jdbc.sql("UPDATE a2a_tasks SET state = 'completed', updated_at = :now, result_text = :text, "
                        + "agent_version = :version, content_hash = :hash, trace_id = :trace "
                        + "WHERE id = :id AND state IN " + ACTIVE
                        + " AND (stopping_reason IS NULL OR stopping_reason <> '" + CANCEL_REQUESTED + "')")
                .param("now", now()).param("text", r.text()).param("version", r.version())
                .param("hash", r.contentHash()).param("trace", r.traceId()).param("id", id).update();
        if (done == 1) {
            log.info("a2a.task.completed taskId={}", id);
        } else {
            finishCanceled(id);
        }
    }

    private void fail(String id, Failure failure) {
        int done = jdbc.sql("UPDATE a2a_tasks SET state = 'failed', updated_at = :now, error_code = :code, "
                        + "error_message = :message, error_reason = :reason "
                        + "WHERE id = :id AND state IN " + ACTIVE
                        + " AND (stopping_reason IS NULL OR stopping_reason <> '" + CANCEL_REQUESTED + "')")
                .param("now", now()).param("code", failure.code()).param("message", failure.message())
                .param("reason", failure.reason()).param("id", id).update();
        if (done == 1) {
            log.warn("a2a.task.failed taskId={} reason={}", id, failure.reason());
        } else {
            finishCanceled(id);
        }
    }

    /** The run stopped because it was told to: canceled when the caller asked, failed when the runtime stops. */
    private void stopped(String id) {
        var task = find(id);
        if (task.isPresent() && RUNTIME_SHUTDOWN.equals(task.get().stoppingReason())) {
            fail(id, new Failure(A2AProtocol.INTERNAL_ERROR, "Agent runtime shut down before the task finished",
                    RUNTIME_SHUTDOWN));
        } else {
            finishCanceled(id);
        }
    }

    private void finishCanceled(String id) {
        if (jdbc.sql("UPDATE a2a_tasks SET state = 'canceled', updated_at = :now WHERE id = :id AND state IN " + ACTIVE)
                .param("now", now()).param("id", id).update() == 1) {
            log.info("a2a.task.canceled taskId={}", id);
        }
    }

    public Optional<Snapshot> get(Owner owner, String agentId, String taskId) {
        return find(taskId).filter(t -> owns(owner, agentId, taskId));
    }

    /**
     * Asks a submitted or working task to stop. A task that had not started yet is canceled at once; a running one is
     * interrupted and given {@code a2a.tasks.cancel-wait} to stop, after which it is reported as still stopping.
     */
    public CancelOutcome cancel(Owner owner, String agentId, String taskId) {
        var before = get(owner, agentId, taskId);
        if (before.isEmpty()) {
            return new CancelOutcome.NotFound();
        }
        if (before.get().state().terminal()) {
            return new CancelOutcome.NotCancelable(before.get());
        }
        OffsetDateTime now = now();
        jdbc.sql("UPDATE a2a_tasks SET state = 'canceled', stopping_reason = :reason, stop_requested_at = :now, "
                        + "updated_at = :now WHERE id = :id AND state = 'submitted'")
                .param("reason", CANCEL_REQUESTED).param("now", now).param("id", taskId).update();
        jdbc.sql("UPDATE a2a_tasks SET stopping_reason = :reason, stop_requested_at = :now, "
                        + "updated_at = :now WHERE id = :id AND state = 'working' "
                        + "AND (stopping_reason IS NULL OR stopping_reason <> :reason)")
                .param("reason", CANCEL_REQUESTED).param("now", now).param("id", taskId).update();
        var run = local.get(taskId);
        if (run != null) {
            run.stop();
        }
        log.info("a2a.task.cancel-requested taskId={} local={}", taskId, run != null);
        var task = awaitStop(taskId, find(taskId).orElseThrow());
        // the run may have finished on its own between the read above and the request
        return task.state() == State.COMPLETED || task.state() == State.FAILED
                ? new CancelOutcome.NotCancelable(task) : new CancelOutcome.Accepted(task);
    }

    private Snapshot awaitStop(String taskId, Snapshot task) {
        long deadline = System.nanoTime() + config.getCancelWait().toNanos();
        while (!task.state().terminal() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(CANCEL_POLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            task = find(taskId).orElseThrow();
        }
        return task;
    }

    private boolean owns(Owner owner, String agentId, String taskId) {
        return jdbc.sql("SELECT COUNT(*) FROM a2a_tasks WHERE id = :id AND tenant_id = :tenant "
                        + "AND owner_subject = :subject AND agent_id = :agent")
                .param("id", taskId).param("tenant", owner.tenantId()).param("subject", owner.subject())
                .param("agent", agentId).query(Integer.class).single() == 1;
    }

    Optional<Snapshot> find(String taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT * FROM a2a_tasks WHERE id = :id").param("id", taskId)
                .query(A2ATaskStore::snapshot).optional();
    }

    private static Snapshot snapshot(ResultSet rs, int row) throws SQLException {
        State state = State.of(rs.getString("state"));
        ConfiguredDefinitionAgent.Response response = state == State.COMPLETED
                ? new ConfiguredDefinitionAgent.Response(rs.getString("agent_id"), rs.getString("agent_version"),
                rs.getString("content_hash"), rs.getString("trace_id"), rs.getString("result_text"))
                : null;
        Failure failure = state == State.FAILED
                ? new Failure(rs.getInt("error_code"), rs.getString("error_message"), rs.getString("error_reason"))
                : null;
        OffsetDateTime stopRequested = rs.getObject("stop_requested_at", OffsetDateTime.class);
        return new Snapshot(rs.getString("id"), rs.getString("context_id"), rs.getString("agent_id"), state,
                rs.getString("stopping_reason"), stopRequested == null ? null : stopRequested.toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), response, failure);
    }

    /**
     * One maintenance round: heartbeat of this instance's active tasks, delivery of cancel requests made through other
     * instances, forced cancel after {@code cancel-timeout}, and (every few rounds) failing orphaned tasks and deleting
     * expired finished ones.
     */
    void tick() {
        OffsetDateTime now = now();
        // only runs this instance really holds: a row whose run died here loses its heartbeat and is swept
        List<String> held = List.copyOf(local.keySet());
        if (!held.isEmpty()) {
            jdbc.sql("UPDATE a2a_tasks SET heartbeat_at = :now WHERE id IN (:ids) AND state IN " + ACTIVE)
                    .param("now", now).param("ids", held).update();
        }
        List<String> cancelRequested = jdbc.sql("SELECT id FROM a2a_tasks WHERE instance_id = :instance "
                        + "AND state = 'working' AND stopping_reason = :reason")
                .param("instance", instanceId).param("reason", CANCEL_REQUESTED).query(String.class).list();
        for (String id : cancelRequested) {
            var run = local.get(id);
            if (run != null && !run.cancellation.isCancelled()) {
                log.info("a2a.task.cancel-delivered taskId={}", id);
                run.stop();
            }
        }
        int forced = jdbc.sql("UPDATE a2a_tasks SET state = 'canceled', updated_at = :now WHERE instance_id = :instance "
                        + "AND state IN " + ACTIVE + " AND stopping_reason = :reason AND stop_requested_at < :cutoff")
                .param("now", now).param("instance", instanceId).param("reason", CANCEL_REQUESTED)
                .param("cutoff", now.minus(config.getCancelTimeout())).update();
        if (forced > 0) {
            log.warn("a2a.task.cancel-forced count={} after={}", forced, config.getCancelTimeout());
        }
        if (ticks++ % SWEEP_EVERY_TICKS == 0) {
            sweep();
        }
    }

    /** Fails orphaned tasks (no heartbeat within the lease) and deletes finished ones past retention. */
    void sweep() {
        OffsetDateTime now = now();
        int orphaned = jdbc.sql("UPDATE a2a_tasks SET state = 'failed', updated_at = :now, error_code = :code, "
                        + "error_message = :message, error_reason = :reason "
                        + "WHERE state IN " + ACTIVE + " AND heartbeat_at < :cutoff")
                .param("now", now).param("code", A2AProtocol.INTERNAL_ERROR)
                .param("message", "Agent runtime stopped before the task finished").param("reason", RUNTIME_STOPPED)
                .param("cutoff", now.minus(config.getLeaseTimeout())).update();
        if (orphaned > 0) {
            log.warn("a2a.task.orphaned count={} lease={}", orphaned, config.getLeaseTimeout());
        }
        jdbc.sql("DELETE FROM a2a_tasks WHERE state IN " + TERMINAL + " AND updated_at < :cutoff")
                .param("cutoff", now.minus(config.getRetention())).update();
    }

    void safeTick() {
        try {
            tick();
        } catch (RuntimeException e) {
            log.warn("a2a.task.maintenance.failed error={}", e.getClass().getSimpleName());
        }
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    @Override
    public void start() {
        var scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon()
                .name("a2a-task-maintenance").factory());
        long period = config.getPollInterval().toMillis();
        scheduler.scheduleWithFixedDelay(this::safeTick, 0, period, TimeUnit.MILLISECONDS);
        maintenance = scheduler;
        acceptTasks();
        log.info("a2a.task.store.started instance={}", instanceId);
    }

    /**
     * Graceful stop: no new tasks; active ones are marked {@link #RUNTIME_SHUTDOWN} (callers see the cooldown) and get
     * {@code shutdown-grace} to finish while heartbeats continue; the rest is interrupted and failed.
     */
    @Override
    public void stop() {
        synchronized (local) {
            running = false;
        }
        if (!local.isEmpty()) {
            jdbc.sql("UPDATE a2a_tasks SET stopping_reason = :reason, stop_requested_at = :now, updated_at = :now "
                            + "WHERE instance_id = :instance AND state IN " + ACTIVE + " AND stopping_reason IS NULL")
                    .param("reason", RUNTIME_SHUTDOWN).param("now", now()).param("instance", instanceId).update();
            log.info("a2a.task.store.draining active={} grace={}", local.size(), config.getShutdownGrace());
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(config.getShutdownGrace().toMillis(), TimeUnit.MILLISECONDS)) {
                local.values().forEach(LocalRun::stop);
                executor.shutdownNow();
                executor.awaitTermination(2, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        int failed = jdbc.sql("UPDATE a2a_tasks SET state = 'failed', updated_at = :now, error_code = :code, "
                        + "error_message = :message, error_reason = :reason "
                        + "WHERE instance_id = :instance AND state IN " + ACTIVE)
                .param("now", now()).param("code", A2AProtocol.INTERNAL_ERROR)
                .param("message", "Agent runtime shut down before the task finished").param("reason", RUNTIME_SHUTDOWN)
                .param("instance", instanceId).update();
        if (failed > 0) {
            log.warn("a2a.task.store.stopped-with-active failed={}", failed);
        }
        var scheduler = maintenance;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    /** False once shutdown began: no new tasks are accepted. */
    @Override
    public boolean isRunning() {
        return running;
    }
}
