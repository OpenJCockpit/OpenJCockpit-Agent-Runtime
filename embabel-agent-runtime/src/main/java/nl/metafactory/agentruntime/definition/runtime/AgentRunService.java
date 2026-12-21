package nl.metafactory.agentruntime.definition.runtime;

import com.embabel.agent.api.validation.guardrails.GuardRailViolationException;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.controlplane.llm.RunLimits;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.resolver.AgentDefinitionResolver;
import org.slf4j.MDC;

import java.util.UUID;
import java.util.function.Supplier;

public class AgentRunService {

    static final String[] MDC_KEYS = {"runId", "traceId", "tenantId", "agentId", "agentVersion"};

    private final AgentDefinitionResolver resolver;
    private final ConfiguredDefinitionAgent agent;
    private final RunRecorder recorder;

    public AgentRunService(AgentDefinitionResolver resolver, ConfiguredDefinitionAgent agent) {
        this(resolver, agent, RunRecorder.NONE);
    }

    public AgentRunService(AgentDefinitionResolver resolver, ConfiguredDefinitionAgent agent, RunRecorder recorder) {
        this.recorder = recorder;
        this.resolver = resolver;
        this.agent = agent;
    }

    /** Messages of the runtime's own failures are safe to show; others may contain data. Embabel wraps some. */
    private static String reason(RuntimeException failure) {
        for (Throwable e = failure; e != null; e = e.getCause()) {
            if (e instanceof AgentResolutionException r) {
                return r.failure() + ": " + r.getMessage();
            }
            if (e instanceof RunLimits.LimitExceededException || e instanceof RunCancellation.RunCancelledException) {
                return e.getMessage();
            }
        }
        return failure.getClass().getSimpleName();
    }

    public ConfiguredDefinitionAgent.Response run(String tenantId, String agentId, String principal, String traceparent,
                                                  String message) {
        return run(tenantId, agentId, principal, traceparent, message, null);
    }

    public ConfiguredDefinitionAgent.Response run(String tenantId, String agentId, String principal, String traceparent,
                                                  String message,
                                                  nl.metafactory.agentruntime.workflowrun.WorkflowRunScope workflow) {
        return run(tenantId, agentId, principal, traceparent, message, workflow, RunCancellation.NONE);
    }

    /**
     * As {@link #run}, cancellable: a cancelled run stops before resolution and before every tool call. When the run
     * returns or fails, its own token is closed, so a thread it left behind performs no further tool calls.
     */
    public ConfiguredDefinitionAgent.Response run(String tenantId, String agentId, String principal, String traceparent,
                                                  String message,
                                                  nl.metafactory.agentruntime.workflowrun.WorkflowRunScope workflow,
                                                  RunCancellation cancellation) {
        return run(UUID.randomUUID().toString(), tenantId, agentId, principal, traceparent, message, workflow,
                cancellation, () -> resolver.resolve(tenantId, agentId));
    }

    /** Runs an agent that does not have to be the active version, with a run id the caller knows beforehand. */
    public ConfiguredDefinitionAgent.Response run(String runId, String tenantId, String agentId, String principal,
                                                  String traceparent, String message,
                                                  nl.metafactory.agentruntime.workflowrun.WorkflowRunScope workflow,
                                                  RunCancellation cancellation, Supplier<PreparedAgent> source) {
        if (cancellation.isCancelled()) {
            throw new RunCancellation.RunCancelledException("run cancelled before it started");
        }
        String traceId = TraceIds.fromTraceparentOrNew(traceparent);
        MDC.put("runId", runId);
        MDC.put("traceId", traceId);
        RunCancellation runToken = cancellation.forRun();
        recorder.started(runId, traceId, tenantId, agentId, principal, message);
        try {
            var prepared = source.get();
            var d = prepared.definition();
            var run = new RunContext(runId, traceId, d.tenantId(), d.agentId(), d.version(), d.contentHash(), principal,
                    workflow, runToken);
            MDC.put("tenantId", run.tenantId());
            MDC.put("agentId", run.agentId());
            MDC.put("agentVersion", run.version());
            recorder.resolved(runId, run.version());
            var response = agent.respond(new ConfiguredDefinitionAgent.Request(prepared, run, message));
            recorder.completed(runId, response.text());
            return response;
        } catch (RuntimeException e) {
            boolean blocked = e instanceof GuardRailViolationException;
            recorder.failed(runId, blocked ? "blocked by a guardrail" : reason(e), !blocked);
            throw e;
        } finally {
            runToken.cancel();
            for (String key : MDC_KEYS) {
                MDC.remove(key);
            }
        }
    }
}
