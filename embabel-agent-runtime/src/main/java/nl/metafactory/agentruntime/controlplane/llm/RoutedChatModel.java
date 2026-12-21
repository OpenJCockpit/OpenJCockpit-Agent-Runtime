package nl.metafactory.agentruntime.controlplane.llm;

import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.List;

/**
 * The chat model of one run: the first route that answers. Falling back repeats only the failed model call, with the
 * conversation so far; tools that already ran do not run again.
 */
final class RoutedChatModel implements ChatModel {

    private static final Logger log = LoggerFactory.getLogger(RoutedChatModel.class);

    private final List<ModelRoute> routes;
    private final RunLimits limits;
    private final RunRecorder recorder;
    private final String runId;

    RoutedChatModel(List<ModelRoute> routes, RunLimits limits, RunRecorder recorder, String runId) {
        this.routes = List.copyOf(routes);
        this.limits = limits;
        this.recorder = recorder;
        this.runId = runId;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        limits.beforeModelCall();
        RuntimeException failure = null;
        for (ModelRoute route : routes) {
            try {
                var response = route.chatModel().call(route.adapt(prompt));
                var usage = response.getMetadata().getUsage();
                recorder.modelCalled(runId, route.label(), tokens(usage.getPromptTokens()),
                        tokens(usage.getCompletionTokens()));
                return response;
            } catch (RuntimeException e) {
                log.warn("agent.model.failed runId={} model={} error={}", runId, route.label(), e.getClass().getSimpleName());
                recorder.event(runId, RunRecorder.EventType.MODEL_FAILED, route.label(), e.getClass().getSimpleName());
                failure = e;
            }
        }
        throw failure;
    }

    private static int tokens(Integer count) {
        return count == null ? 0 : count;
    }

    @Override
    public ChatOptions getOptions() {
        return ToolCallingChatOptions.builder().build();
    }
}
