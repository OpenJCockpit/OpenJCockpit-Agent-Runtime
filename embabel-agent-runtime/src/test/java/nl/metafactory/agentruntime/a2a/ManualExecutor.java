package nl.metafactory.agentruntime.a2a;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

/** Queues submitted work and runs it only when the test says so, on the test thread. */
final class ManualExecutor extends AbstractExecutorService {

    private final Queue<Runnable> queued = new ArrayDeque<>();
    private final boolean ignoreCancel;
    private boolean shutdown;

    ManualExecutor() {
        this(false);
    }

    /** @param ignoreCancel futures still run after {@code cancel}, like a thread that had already started */
    ManualExecutor(boolean ignoreCancel) {
        this.ignoreCancel = ignoreCancel;
    }

    @Override
    protected <T> java.util.concurrent.RunnableFuture<T> newTaskFor(Runnable runnable, T value) {
        if (!ignoreCancel) {
            return super.newTaskFor(runnable, value);
        }
        return new java.util.concurrent.FutureTask<>(runnable, value) {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                return false;
            }
        };
    }

    @Override
    public void execute(Runnable command) {
        queued.add(command);
    }

    void runAll() {
        Runnable next;
        while ((next = queued.poll()) != null) {
            next.run();
        }
    }

    int queued() {
        return queued.size();
    }

    @Override
    public void shutdown() {
        shutdown = true;
    }

    @Override
    public List<Runnable> shutdownNow() {
        shutdown = true;
        var pending = List.copyOf(queued);
        queued.clear();
        return pending;
    }

    @Override
    public boolean isShutdown() {
        return shutdown;
    }

    @Override
    public boolean isTerminated() {
        return shutdown && queued.isEmpty();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        return isTerminated();
    }
}
