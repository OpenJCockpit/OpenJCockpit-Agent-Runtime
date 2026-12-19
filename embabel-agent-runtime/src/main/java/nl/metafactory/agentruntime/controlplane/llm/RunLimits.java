package nl.metafactory.agentruntime.controlplane.llm;

import nl.metafactory.agentruntime.definition.runtime.RunCancellation;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * The limits of one run. Embabel turns an exception of a tool into an answer for the model, so a run that used up its
 * tool calls is ended at its next model call.
 */
public final class RunLimits {

    public static final class LimitExceededException extends RuntimeException {
        LimitExceededException(String message) {
            super(message);
        }
    }

    private final int maxModelCalls;
    private final int maxToolCalls;
    private final RunCancellation cancellation;
    private final AtomicInteger modelCalls = new AtomicInteger();
    private final AtomicInteger toolCalls = new AtomicInteger();

    public RunLimits(int maxModelCalls, int maxToolCalls, RunCancellation cancellation) {
        this.maxModelCalls = maxModelCalls;
        this.maxToolCalls = maxToolCalls;
        this.cancellation = cancellation;
    }

    void beforeModelCall() {
        if (cancellation.isCancelled()) {
            throw new RunCancellation.RunCancelledException("run cancelled or already ended");
        }
        if (toolCalls.get() > maxToolCalls) {
            throw new LimitExceededException("more than " + maxToolCalls + " tool calls");
        }
        if (modelCalls.incrementAndGet() > maxModelCalls) {
            throw new LimitExceededException("more than " + maxModelCalls + " model calls");
        }
    }

    /** False: the limit is reached and the tool must not run. */
    public boolean takeToolCall() {
        return toolCalls.incrementAndGet() <= maxToolCalls;
    }
}
