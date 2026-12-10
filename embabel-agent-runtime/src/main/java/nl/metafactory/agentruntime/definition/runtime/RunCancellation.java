package nl.metafactory.agentruntime.definition.runtime;

/**
 * Cooperative cancellation of one agent run. Interrupting the worker thread stops a blocking LLM call, but a run can
 * outlive an interrupt (a library that swallows it, a tool call on another thread); this flag is checked before every
 * tool call, so a cancelled run never performs another side effect such as a git write.
 */
public final class RunCancellation {

    /** For runs that cannot be cancelled (synchronous callers). */
    public static final RunCancellation NONE = new RunCancellation();

    private final RunCancellation parent;
    private volatile boolean cancelled;

    public RunCancellation() {
        this(null);
    }

    private RunCancellation(RunCancellation parent) {
        this.parent = parent;
    }

    /**
     * The token of one run: cancelled when this one is, and closed by the run itself when it ends. Model libraries
     * can abandon a worker thread on a timeout without stopping it (Embabel's operation timeout does); closing the
     * run's token makes such a thread fail at its next tool call instead of writing on after the run is over.
     */
    public RunCancellation forRun() {
        return new RunCancellation(this);
    }

    public void cancel() {
        if (this == NONE) {
            throw new IllegalStateException("RunCancellation.NONE cannot be cancelled");
        }
        cancelled = true;
    }

    public boolean isCancelled() {
        return cancelled || parent != null && parent.isCancelled();
    }

    /** Thrown when a cancelled run reaches a cancellation point. */
    public static final class RunCancelledException extends RuntimeException {

        public RunCancelledException(String message) {
            super(message);
        }
    }
}
