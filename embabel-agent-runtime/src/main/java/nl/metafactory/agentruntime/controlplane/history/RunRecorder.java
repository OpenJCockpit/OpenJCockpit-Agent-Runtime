package nl.metafactory.agentruntime.controlplane.history;

/** What happens in a run, for its history. An implementation never fails a run. */
public interface RunRecorder {

    enum EventType { MODEL_CALL, MODEL_FAILED, TOOL_CALL, TOOL_DENIED, APPROVAL }

    RunRecorder NONE = new RunRecorder() {
    };

    default void started(String runId, String traceId, String tenant, String agentId, String principal, String input) {
    }

    default void resolved(String runId, String agentVersion) {
    }

    default void modelCalled(String runId, String model, int inputTokens, int outputTokens) {
    }

    default void event(String runId, EventType type, String subject, String detail) {
    }

    default void completed(String runId, String output) {
    }

    /** @param keepInput false when the input may not be kept, such as text a guardrail blocked */
    default void failed(String runId, String error, boolean keepInput) {
    }
}
