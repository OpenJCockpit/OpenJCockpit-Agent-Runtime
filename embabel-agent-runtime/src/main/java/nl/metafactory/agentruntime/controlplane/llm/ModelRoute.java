package nl.metafactory.agentruntime.controlplane.llm;

import com.embabel.common.ai.model.LlmOptions;
import com.embabel.common.ai.prompt.PromptContributor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.List;
import java.util.function.Supplier;

/**
 * One model an agent can be answered by, with the options of its own provider.
 *
 * @param jsonToolResults Gemini accepts tool results as JSON only
 */
public record ModelRoute(String profile, String provider, String model, ChatModel chatModel,
                         Supplier<ChatOptions> options, List<PromptContributor> contributors, boolean jsonToolResults) {

    /** The same conversation and tools, with this route's options. */
    Prompt adapt(Prompt prompt) {
        ChatOptions own = options.get();
        if (own instanceof ToolCallingChatOptions target && prompt.getOptions() instanceof ToolCallingChatOptions source) {
            own = target.mutate().toolCallbacks(source.getToolCallbacks()).build();
        }
        return new Prompt(prompt.getInstructions(), own);
    }

    public String label() {
        return provider + "/" + model;
    }

    static LlmOptions llmOptions(Double temperature, Double topP, Integer maxTokens) {
        var options = new LlmOptions();
        options.setTemperature(temperature);
        options.setTopP(topP);
        options.setMaxTokens(maxTokens);
        return options;
    }
}
