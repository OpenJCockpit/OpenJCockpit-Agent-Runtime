package nl.metafactory.agentruntime.definition.runtime;

import com.embabel.agent.api.tool.Tool;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;

@FunctionalInterface
public interface ToolCallAuthorizer {

    record Decision(boolean allowed, String reason) {

        public static Decision allow() {
            return new Decision(true, null);
        }

        public static Decision deny(String reason) {
            return new Decision(false, reason);
        }
    }

    Decision authorize(RunContext run, String toolId);

    default Decision authorize(RunContext run, String toolId, String input, RunRecorder recorder) {
        return authorize(run, toolId);
    }

    /** What the model gets to see of a result. */
    default Tool.Result inspect(Tool.Result result) {
        return result;
    }
}
