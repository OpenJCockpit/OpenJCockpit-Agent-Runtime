package nl.metafactory.agentruntime.controlplane.llm;

import com.embabel.agent.spi.support.springai.JsonWrappingToolResponseContentAdapter;
import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import com.embabel.agent.spi.support.springai.ToolResponseContentAdapter;
import com.embabel.common.ai.model.ByRoleModelSelectionCriteria;
import com.embabel.common.ai.model.LlmOptions;
import com.embabel.common.ai.model.ModelProvider;
import com.embabel.common.ai.model.PreResolvedModelSelectionCriteria;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec;
import nl.metafactory.agentruntime.controlplane.spec.ModelProfileSpec;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/** Gives a run the models of its profile and fallbacks, at any mix of providers. */
public class ModelRouter {

    private final Supplier<ModelProvider> models;
    private final ChatModels chatModels;
    private final SecretResolver secrets;

    public ModelRouter(Supplier<ModelProvider> models, ChatModels chatModels, SecretResolver secrets) {
        this.models = models;
        this.chatModels = chatModels;
        this.secrets = secrets;
    }

    /** @param provider null for a profile with a role */
    public ModelRoute route(String profileId, ModelProfileSpec profile, String providerId, LlmProviderSpec provider) {
        if (provider != null) {
            var model = chatModels.model(provider, profile.model(), secrets.resolve(provider.credentialRef()));
            return new ModelRoute(profileId, providerId, profile.model(), model,
                    () -> ChatModels.options(provider, profile), List.of(), provider.type() == LlmProviderSpec.Type.GEMINI);
        }
        var service = (SpringAiLlmService) models.get().getLlm(new ByRoleModelSelectionCriteria(profile.role()));
        return new ModelRoute(profileId, service.getProvider(), service.getName(), service.getChatModel(),
                () -> service.getOptionsConverter().convertOptions(
                        ModelRoute.llmOptions(profile.temperature(), profile.topP(), profile.maxTokens()), service.getName()),
                service.getPromptContributors(), false);
    }

    /** What Embabel runs one interaction with. Its timeout covers the whole run, tools included. */
    public static LlmOptions llmFor(List<ModelRoute> routes, RunLimits limits, RunRecorder recorder, String runId,
                                    Duration timeout) {
        ModelRoute first = routes.getFirst();
        var tools = routes.stream().anyMatch(ModelRoute::jsonToolResults)
                ? new JsonWrappingToolResponseContentAdapter() : ToolResponseContentAdapter.PASSTHROUGH;
        var service = new SpringAiLlmService(first.model(), first.provider(),
                new RoutedChatModel(routes, limits, recorder, runId),
                // every route replaces these with its own options
                (options, model) -> ToolCallingChatOptions.builder().build(),
                null, first.contributors(), null, false, tools);
        return LlmOptions.fromCriteria(new PreResolvedModelSelectionCriteria<>(service)).withTimeout(timeout);
    }
}
