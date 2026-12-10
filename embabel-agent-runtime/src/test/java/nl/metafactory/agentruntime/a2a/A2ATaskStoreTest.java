package nl.metafactory.agentruntime.a2a;

import nl.metafactory.agentruntime.a2a.A2ATaskStore.CancelOutcome;
import nl.metafactory.agentruntime.a2a.A2ATaskStore.Failure;
import nl.metafactory.agentruntime.a2a.A2ATaskStore.Owner;
import nl.metafactory.agentruntime.a2a.A2ATaskStore.Snapshot;
import nl.metafactory.agentruntime.a2a.A2ATaskStore.State;
import nl.metafactory.agentruntime.definition.runtime.ConfiguredDefinitionAgent;
import nl.metafactory.agentruntime.definition.runtime.RunCancellation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class A2ATaskStoreTest {

    static final Owner OWNER = new Owner("local", "svc");
    static final String AGENT = "qa-engineer";
    static final ConfiguredDefinitionAgent.Response DONE =
            new ConfiguredDefinitionAgent.Response(AGENT, "1.2.0", "hash", "trace", "done");
    static final Function<RuntimeException, Failure> CLASSIFY =
            e -> new Failure(A2AProtocol.INTERNAL_ERROR, "Internal error", "X");

    TaskStoreDatabase db;
    ManualExecutor executor;
    MutableClock clock;
    A2ATaskStore store;
    final List<ExecutorService> threads = new ArrayList<>();

    @BeforeEach
    void setUp() {
        db = new TaskStoreDatabase();
        executor = new ManualExecutor();
        clock = new MutableClock(Instant.parse("2026-12-10T10:00:00Z"));
        store = db.store(TaskStoreDatabase.config(2), executor, clock);
    }

    @AfterEach
    void tearDown() {
        threads.forEach(ExecutorService::shutdownNow);
        Thread.interrupted(); // the manual executor runs cancelled work on the test thread
    }

    private ExecutorService realThreads() {
        var pool = Executors.newVirtualThreadPerTaskExecutor();
        threads.add(pool);
        return pool;
    }

    private static nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties.A2a.Tasks config(java.util.function.Consumer<nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties.A2a.Tasks> c) {
        var tasks = TaskStoreDatabase.config(2);
        c.accept(tasks);
        return tasks;
    }

    private Snapshot submit(Function<RunCancellation, ConfiguredDefinitionAgent.Response> work) {
        return store.submit(OWNER, AGENT, null, work, CLASSIFY).orElseThrow();
    }

    private State state(A2ATaskStore s, String id) {
        return s.get(OWNER, AGENT, id).orElseThrow().state();
    }

    /** Work that blocks until interrupted (like a model call in flight) and signals when it started. */
    private static Function<RunCancellation, ConfiguredDefinitionAgent.Response> blockingWork(CountDownLatch started) {
        return c -> {
            started.countDown();
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException e) {
                throw new RunCancellation.RunCancelledException("interrupted");
            }
            return DONE;
        };
    }

    @Test
    void aTaskIsStoredSubmittedThenCompletesWithTheResponse() {
        var task = submit(c -> DONE);

        assertThat(task.state()).isEqualTo(State.SUBMITTED);
        assertThat(task.contextId()).isNotBlank();
        executor.runAll();

        var done = store.get(OWNER, AGENT, task.id()).orElseThrow();
        assertThat(done.state()).isEqualTo(State.COMPLETED);
        assertThat(done.response()).isEqualTo(DONE);
        assertThat(store.activeLocal()).isZero();
    }

    @Test
    void aTaskSurvivesTheStoreInstanceThatCreatedIt() {
        var task = submit(c -> DONE);
        executor.runAll();

        var restarted = db.store(TaskStoreDatabase.config(2), new ManualExecutor(), clock);

        assertThat(restarted.get(OWNER, AGENT, task.id()).orElseThrow().response().text()).isEqualTo("done");
    }

    @Test
    void theCallersContextIdIsKept() {
        var task = store.submit(OWNER, AGENT, "ctx-1", c -> DONE, CLASSIFY).orElseThrow();

        assertThat(task.contextId()).isEqualTo("ctx-1");
    }

    @Test
    void aFailedRunIsClassified() {
        var task = submit(c -> {
            throw new IllegalStateException("secret");
        });
        executor.runAll();

        var failed = store.get(OWNER, AGENT, task.id()).orElseThrow();
        assertThat(failed.state()).isEqualTo(State.FAILED);
        assertThat(failed.failure()).isEqualTo(new Failure(A2AProtocol.INTERNAL_ERROR, "Internal error", "X"));
    }

    @Test
    void anUndeclaredCheckedExceptionFailsTheTaskToo() {
        var task = submit(c -> {
            A2ATaskStoreTest.<RuntimeException>sneakyThrow(new java.io.IOException("kotlin may throw this undeclared"));
            return DONE;
        });
        executor.runAll();

        assertThat(state(store, task.id())).isEqualTo(State.FAILED);
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(Throwable e) throws E {
        throw (E) e;
    }

    @Test
    void anErrorFailsTheTaskInsteadOfLeavingItWorking() {
        var task = submit(c -> {
            throw new StackOverflowError();
        });
        executor.runAll();

        assertThat(store.get(OWNER, AGENT, task.id()).orElseThrow().failure().message()).isEqualTo("Internal error");
    }

    @Test
    void aTaskIsInvisibleToOtherOwnersAndOtherAgents() {
        var task = submit(c -> DONE);

        assertThat(store.get(new Owner("other", "svc"), AGENT, task.id())).isEmpty();
        assertThat(store.get(new Owner("local", "someone-else"), AGENT, task.id())).isEmpty();
        assertThat(store.get(OWNER, "software-developer", task.id())).isEmpty();
        assertThat(store.cancel(new Owner("other", "svc"), AGENT, task.id())).isInstanceOf(CancelOutcome.NotFound.class);
        assertThat(store.get(OWNER, AGENT, "unknown")).isEmpty();
        assertThat(store.get(OWNER, AGENT, null)).isEmpty();
    }

    @Test
    void aTaskCancelledBeforeItStartsIsCanceledAtOnceAndNeverRuns() {
        var ran = new AtomicBoolean();
        var task = submit(c -> {
            ran.set(true);
            return DONE;
        });

        var outcome = store.cancel(OWNER, AGENT, task.id());
        executor.runAll();

        assertThat(outcome).isInstanceOfSatisfying(CancelOutcome.Accepted.class,
                a -> assertThat(a.task().state()).isEqualTo(State.CANCELED));
        assertThat(ran).isFalse();
    }

    @Test
    void aCancelThatLandsAfterTheWorkerPickedTheTaskUpStillPreventsTheRun() {
        var racing = new ManualExecutor(true);
        var raced = db.store(TaskStoreDatabase.config(2), racing, clock);
        var ran = new AtomicBoolean();
        var task = raced.submit(OWNER, AGENT, null, c -> {
            ran.set(true);
            return DONE;
        }, CLASSIFY).orElseThrow();

        raced.cancel(OWNER, AGENT, task.id());
        racing.runAll(); // the future ignored the cancel, as when the thread had already started

        assertThat(ran).isFalse();
        assertThat(state(raced, task.id())).isEqualTo(State.CANCELED);
    }

    @Test
    void aRunningTaskStopsQuicklyWhenCancelledOnTheInstanceRunningIt() throws Exception {
        var fast = db.store(config(t -> t.setCancelWait(Duration.ofSeconds(5))), realThreads(), Clock.systemUTC());
        var started = new CountDownLatch(1);
        var task = fast.submit(OWNER, AGENT, null, blockingWork(started), CLASSIFY).orElseThrow();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        long t0 = System.nanoTime();
        var outcome = fast.cancel(OWNER, AGENT, task.id());

        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(2));
        assertThat(outcome).isInstanceOfSatisfying(CancelOutcome.Accepted.class, a -> {
            assertThat(a.task().state()).isEqualTo(State.CANCELED);
            assertThat(a.task().response()).isNull();
        });
    }

    @Test
    void aCancelReceivedByAnotherInstanceReachesTheRunWithinAPollInterval() throws Exception {
        var config = config(t -> t.setCancelWait(Duration.ofSeconds(5)));
        var runner = new A2ATaskStore(db.jdbc, config, realThreads(), Clock.systemUTC());
        runner.start();
        var other = db.store(config, new ManualExecutor(), Clock.systemUTC());
        try {
            var started = new CountDownLatch(1);
            var task = runner.submit(OWNER, AGENT, null, blockingWork(started), CLASSIFY).orElseThrow();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

            var outcome = other.cancel(OWNER, AGENT, task.id());

            assertThat(outcome).isInstanceOfSatisfying(CancelOutcome.Accepted.class,
                    a -> assertThat(a.task().state()).isEqualTo(State.CANCELED));
        } finally {
            runner.stop();
        }
    }

    @Test
    void aRunThatDoesNotStopInTimeIsReportedStoppingThenCanceledAndItsResultDropped() {
        var during = new AtomicReference<CancelOutcome>();
        var id = new AtomicReference<String>();
        id.set(submit(c -> {
            during.set(store.cancel(OWNER, AGENT, id.get())); // waits cancel-wait: the run is "in its model call"
            Thread.interrupted();
            return DONE;
        }).id());

        executor.runAll();

        assertThat(during.get()).isInstanceOfSatisfying(CancelOutcome.Accepted.class, a -> {
            assertThat(a.task().state()).isEqualTo(State.WORKING);
            assertThat(a.task().stopping()).isTrue();
            assertThat(a.task().stoppingReason()).isEqualTo(A2ATaskStore.CANCEL_REQUESTED);
            assertThat(a.task().stopRequestedAt()).isNotNull();
        });
        var task = store.get(OWNER, AGENT, id.get()).orElseThrow();
        assertThat(task.state()).isEqualTo(State.CANCELED);
        assertThat(task.response()).isNull();
    }

    @Test
    void aFailureAfterACancelRequestEndsCanceled() {
        var id = new AtomicReference<String>();
        id.set(submit(c -> {
            Thread.currentThread().interrupt(); // cancel-wait gives up at once
            store.cancel(OWNER, AGENT, id.get());
            Thread.interrupted();
            throw new IllegalStateException("failed while stopping");
        }).id());

        executor.runAll();

        assertThat(state(store, id.get())).isEqualTo(State.CANCELED);
    }

    @Test
    void aRunIgnoringTheCancelIsForcedCanceledAfterTheCancelTimeout() {
        var id = new AtomicReference<String>();
        var stillWorking = new AtomicReference<State>();
        id.set(submit(c -> {
            Thread.currentThread().interrupt();
            store.cancel(OWNER, AGENT, id.get());
            Thread.interrupted();
            stillWorking.set(state(store, id.get()));
            clock.advance(Duration.ofSeconds(31));
            store.tick();
            return DONE;
        }).id());

        executor.runAll();

        assertThat(stillWorking.get()).isEqualTo(State.WORKING);
        assertThat(state(store, id.get())).isEqualTo(State.CANCELED);
    }

    @Test
    void finishedTasksAreNotCancelable() {
        var task = submit(c -> DONE);
        executor.runAll();
        var canceled = submit(c -> DONE);
        store.cancel(OWNER, AGENT, canceled.id());

        assertThat(store.cancel(OWNER, AGENT, task.id())).isInstanceOfSatisfying(CancelOutcome.NotCancelable.class,
                n -> assertThat(n.task().state()).isEqualTo(State.COMPLETED));
        assertThat(store.cancel(OWNER, AGENT, canceled.id())).isInstanceOf(CancelOutcome.NotCancelable.class);
    }

    @Test
    void aRunThatCompletesWhileTheCancelIsBeingRequestedIsNotCancelable() {
        String id = submit(c -> DONE).id();
        // the run finishes right after the cancel's first read, before its stop request
        var racing = new A2ATaskStore(db.jdbc, TaskStoreDatabase.config(2), executor, clock) {
            @Override
            Optional<Snapshot> find(String taskId) {
                var found = super.find(taskId);
                executor.runAll();
                return found;
            }
        };

        assertThat(racing.cancel(OWNER, AGENT, id)).isInstanceOfSatisfying(CancelOutcome.NotCancelable.class,
                n -> assertThat(n.task().state()).isEqualTo(State.COMPLETED));
    }

    @Test
    void activeTasksArePerInstanceCappedAndFinishedOnesFreeCapacity() {
        submit(c -> DONE);
        submit(c -> DONE);

        assertThat(store.submit(OWNER, AGENT, null, c -> DONE, CLASSIFY)).isEmpty();
        executor.runAll();
        assertThat(store.submit(OWNER, AGENT, null, c -> DONE, CLASSIFY)).isPresent();
    }

    @Test
    void aStoreThatIsNotRunningAcceptsNoTasks() {
        var stopped = new A2ATaskStore(db.jdbc, TaskStoreDatabase.config(2), executor, clock);

        assertThat(stopped.isRunning()).isFalse();
        assertThat(stopped.submit(OWNER, AGENT, null, c -> DONE, CLASSIFY)).isEmpty();
    }

    @Test
    void heartbeatsKeepHeldTasksAliveAndOrphansAreFailed() {
        var held = submit(c -> DONE); // queued, so held by this instance
        var orphanOwner = db.store(TaskStoreDatabase.config(2), new ManualExecutor(), clock);
        var orphan = orphanOwner.submit(OWNER, AGENT, null, c -> DONE, CLASSIFY).orElseThrow(); // its instance "dies"

        clock.advance(Duration.ofSeconds(20));
        store.tick();
        clock.advance(Duration.ofSeconds(20));
        store.sweep();

        assertThat(state(store, held.id())).isEqualTo(State.SUBMITTED);
        var failed = store.get(OWNER, AGENT, orphan.id()).orElseThrow();
        assertThat(failed.state()).isEqualTo(State.FAILED);
        assertThat(failed.failure().reason()).isEqualTo(A2ATaskStore.RUNTIME_STOPPED);
    }

    @Test
    void finishedTasksAreDeletedAfterRetentionButActiveOnesAreKept() {
        var finished = submit(c -> DONE);
        executor.runAll();
        var active = submit(c -> DONE);

        clock.advance(Duration.ofHours(1).plusSeconds(1));
        store.tick(); // the first tick also sweeps; the heartbeat keeps the active one

        assertThat(store.get(OWNER, AGENT, finished.id())).isEmpty();
        assertThat(store.get(OWNER, AGENT, active.id())).isPresent();
    }

    @Test
    void shutdownLetsRunningTasksFinishWithinTheGraceAndShowsTheCooldown() throws Exception {
        var draining = new A2ATaskStore(db.jdbc, config(t -> t.setShutdownGrace(Duration.ofSeconds(5))),
                realThreads(), Clock.systemUTC());
        draining.start();
        var started = new CountDownLatch(1);
        var seenDuringShutdown = new AtomicReference<Snapshot>();
        var id = new AtomicReference<String>();
        var submitted = new CountDownLatch(1);
        id.set(draining.submit(OWNER, AGENT, null, c -> {
            started.countDown();
            await(submitted);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            Snapshot seen = draining.get(OWNER, AGENT, id.get()).orElseThrow();
            while (System.nanoTime() < deadline && seen.stoppingReason() == null) {
                Thread.onSpinWait();
                seen = draining.get(OWNER, AGENT, id.get()).orElseThrow();
            }
            seenDuringShutdown.set(seen);
            return DONE;
        }, CLASSIFY).orElseThrow().id());
        submitted.countDown();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        draining.stop();

        assertThat(seenDuringShutdown.get().stoppingReason()).isEqualTo(A2ATaskStore.RUNTIME_SHUTDOWN);
        assertThat(seenDuringShutdown.get().stopping()).isTrue();
        assertThat(state(draining, id.get())).isEqualTo(State.COMPLETED);
        assertThat(draining.isRunning()).isFalse();
        assertThat(draining.submit(OWNER, AGENT, null, c -> DONE, CLASSIFY)).isEmpty();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void shutdownInterruptsAndFailsTasksThatOutliveTheGrace() throws Exception {
        var draining = new A2ATaskStore(db.jdbc, TaskStoreDatabase.config(2), realThreads(), Clock.systemUTC());
        draining.start();
        var started = new CountDownLatch(1);
        var task = draining.submit(OWNER, AGENT, null, blockingWork(started), CLASSIFY).orElseThrow();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        draining.stop();

        var failed = draining.get(OWNER, AGENT, task.id()).orElseThrow();
        assertThat(failed.state()).isEqualTo(State.FAILED);
        assertThat(failed.failure().reason()).isEqualTo(A2ATaskStore.RUNTIME_SHUTDOWN);
    }

    @Test
    void shutdownFailsTasksThatNeverStarted() {
        var task = submit(c -> DONE); // queued on the manual executor, never run

        store.stop();

        assertThat(store.get(OWNER, AGENT, task.id()).orElseThrow().failure().reason())
                .isEqualTo(A2ATaskStore.RUNTIME_SHUTDOWN);
    }

    @Test
    void aDatabaseOutageOnSubmitLeavesNoPhantomRunAndMaintenanceSurvivesIt() {
        db.jdbc.sql("DROP TABLE a2a_tasks").update();

        assertThatThrownBy(() -> submit(c -> DONE)).isInstanceOf(DataAccessException.class);
        assertThat(store.activeLocal()).isZero();
        store.safeTick();
    }

    @Test
    void aFailureWhileACancelFromAnotherInstanceIsUndeliveredEndsCanceled() {
        var id = new AtomicReference<String>();
        id.set(submit(c -> {
            // another instance recorded the cancel; this instance's poll has not delivered it yet
            db.jdbc.sql("UPDATE a2a_tasks SET stopping_reason = 'CANCEL_REQUESTED', stop_requested_at = updated_at")
                    .update();
            throw new IllegalStateException("failed meanwhile");
        }).id());

        executor.runAll();

        assertThat(state(store, id.get())).isEqualTo(State.CANCELED);
    }

    @Test
    void anInterruptedShutdownStillFailsItsActiveTasks() {
        var task = submit(c -> DONE);

        Thread.currentThread().interrupt();
        store.stop();

        assertThat(Thread.interrupted()).as("the interrupt is preserved").isTrue();
        assertThat(state(store, task.id())).isEqualTo(State.FAILED);
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
