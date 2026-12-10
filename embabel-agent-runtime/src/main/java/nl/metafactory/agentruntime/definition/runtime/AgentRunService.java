package nl.metafactory.agentruntime.definition.runtime;

import nl.metafactory.agentruntime.definition.resolver.AgentDefinitionResolver;
import org.slf4j.MDC;

import java.util.UUID;

public class AgentRunService {

    static final String[] MDC_KEYS = {"runId", "traceId", "tenantId", "agentId", "agentVersion"};

    private final AgentDefinitionResolver resolver;
    private final ConfiguredDefinitionAgent agent;

    public AgentRunService(AgentDefinitionResolver resolver, ConfiguredDefinitionAgent agent) {
        this.resolver = resolver;
        this.agent = agent;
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
        if (cancellation.isCancelled()) {
            throw new RunCancellation.RunCancelledException("run cancelled before it started");
        }
        String traceId = TraceIds.fromTraceparentOrNew(traceparent);
        String runId = UUID.randomUUID().toString();
        MDC.put("runId", runId);
        MDC.put("traceId", traceId);
        RunCancellation runToken = cancellation.forRun();
        try {
            var prepared = resolver.resolve(tenantId, agentId);
            var d = prepared.definition();
            var run = new RunContext(runId, traceId, d.tenantId(), d.agentId(), d.version(), d.contentHash(), principal,
                    workflow, runToken);
            MDC.put("tenantId", run.tenantId());
            MDC.put("agentId", run.agentId());
            MDC.put("agentVersion", run.version());
            return agent.respond(new ConfiguredDefinitionAgent.Request(prepared, run, message));
        } finally {
            runToken.cancel();
            for (String key : MDC_KEYS) {
                MDC.remove(key);
            }
        }
    }
}
