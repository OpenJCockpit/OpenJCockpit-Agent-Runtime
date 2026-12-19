package nl.metafactory.agentruntime.definition.runtime;

import com.embabel.agent.api.tool.Tool;
import com.embabel.agent.api.tool.ToolCallContext;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.definition.tool.RegisteredAgentTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

final class SnapshotBoundTool implements Tool {

    private static final Logger log = LoggerFactory.getLogger(SnapshotBoundTool.class);

    private final RegisteredAgentTool registered;
    private final Set<String> allowedToolIds;
    private final ToolCallAuthorizer authorizer;
    private final RunContext run;
    private final RunRecorder recorder;

    SnapshotBoundTool(RegisteredAgentTool registered, Set<String> allowedToolIds, ToolCallAuthorizer authorizer,
                      RunContext run) {
        this(registered, allowedToolIds, authorizer, run, RunRecorder.NONE);
    }

    SnapshotBoundTool(RegisteredAgentTool registered, Set<String> allowedToolIds, ToolCallAuthorizer authorizer,
                      RunContext run, RunRecorder recorder) {
        this.recorder = recorder;
        this.registered = registered;
        this.allowedToolIds = Set.copyOf(allowedToolIds);
        this.authorizer = authorizer;
        this.run = run;
    }

    @Override
    public Definition getDefinition() {
        return registered.tool().getDefinition();
    }

    @Override
    public Metadata getMetadata() {
        return registered.tool().getMetadata();
    }

    @Override
    public Result call(String input) {
        return call(input, null);
    }

    @Override
    public Result call(String input, ToolCallContext context) {
        if (run.cancellation().isCancelled()) {
            log.warn("agent.tool.denied reason=run-cancelled tool={} {}", registered.id(), run.logFields());
            throw new RunCancellation.RunCancelledException("run cancelled or already ended; tool " + registered.id() + " not invoked");
        }
        if (!allowedToolIds.contains(registered.id())) {
            log.warn("agent.tool.denied reason=not-in-snapshot tool={} {}", registered.id(), run.logFields());
            return Result.error("tool " + registered.id() + " is not permitted for this run");
        }
        var decision = authorizer.authorize(run, registered.id(), input, recorder);
        if (!decision.allowed()) {
            log.warn("agent.tool.denied reason=policy tool={} {}", registered.id(), run.logFields());
            recorder.event(run.runId(), RunRecorder.EventType.TOOL_DENIED, registered.id(), decision.reason());
            return Result.error("tool " + registered.id() + " was denied by policy");
        }
        // a person may have taken long to approve
        if (run.cancellation().isCancelled()) {
            throw new RunCancellation.RunCancelledException("run ended; tool " + registered.id() + " not invoked");
        }
        log.info("agent.tool.invoked tool={} {}", registered.id(), run.logFields());
        recorder.event(run.runId(), RunRecorder.EventType.TOOL_CALL, registered.id(), null);
        return authorizer.inspect(invoke(input, context));
    }

    private Result invoke(String input, ToolCallContext context) {
        if (registered.tool() instanceof nl.metafactory.agentruntime.definition.tool.RunScopedTool scoped) {
            return scoped.call(input, run);
        }
        return context == null ? registered.tool().call(input) : registered.tool().call(input, context);
    }
}
