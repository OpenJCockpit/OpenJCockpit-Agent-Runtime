package nl.metafactory.agentruntime.controlplane.llm;

import com.anthropic.core.Timeout;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import io.micrometer.observation.ObservationRegistry;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec;
import nl.metafactory.agentruntime.controlplane.spec.ModelProfileSpec;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds the native Spring AI chat model of a provider. Clients hold connections and threads, so they are shared by
 * every run with the same settings and credential.
 */
public class ChatModels {

    private static final int MAX_CLIENTS = 64;

    /** A plain class: a record's toString would print the credential. */
    private static final class Key {
        private final LlmProviderSpec provider;
        private final String model;
        private final String credential;

        private Key(LlmProviderSpec provider, String model, String credential) {
            this.provider = provider;
            this.model = model;
            this.credential = credential;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && provider.equals(key.provider) && model.equals(key.model)
                    && java.util.Objects.equals(credential, key.credential);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(provider, model, credential);
        }
    }

    private final ObservationRegistry observations;
    private final Map<Key, ChatModel> clients = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, ChatModel> eldest) {
            return size() > MAX_CLIENTS;
        }
    };

    public ChatModels(ObservationRegistry observations) {
        this.observations = observations;
    }

    public synchronized ChatModel model(LlmProviderSpec provider, String model, String credential) {
        return clients.computeIfAbsent(new Key(provider, model, credential), key -> create(provider, model, credential));
    }

    private ChatModel create(LlmProviderSpec provider, String model, String credential) {
        var tools = ToolCallingManager.builder().observationRegistry(observations).build();
        return switch (provider.type()) {
            case OPENAI, OPENAI_COMPATIBLE, AZURE_OPENAI -> OpenAiChatModel.builder()
                    .options(openAi(provider, model, credential)).observationRegistry(observations)
                    .toolCallingManager(tools)
                    .httpClientBuilderCustomizer(http -> http.timeout(com.openai.core.Timeout.builder()
                            .connect(Duration.ofSeconds(provider.connectTimeout()))
                            .read(Duration.ofSeconds(provider.requestTimeout()))
                            .request(Duration.ofSeconds(provider.requestTimeout())).build()))
                    .build();
            case ANTHROPIC -> AnthropicChatModel.builder()
                    .options(AnthropicChatOptions.builder().model(model).baseUrl(provider.endpoint()).apiKey(credential)
                            .maxRetries(provider.retries()).proxy(proxy(provider)).customHeaders(provider.headers())
                            .timeout(Duration.ofSeconds(provider.requestTimeout())).build())
                    .httpClientBuilderCustomizer(http -> http.timeout(Timeout.builder()
                            .connect(Duration.ofSeconds(provider.connectTimeout()))
                            .read(Duration.ofSeconds(provider.requestTimeout()))
                            .request(Duration.ofSeconds(provider.requestTimeout())).build()))
                    .observationRegistry(observations).toolCallingManager(tools).build();
            case GEMINI -> GoogleGenAiChatModel.builder()
                    .genAiClient(Client.builder().apiKey(credential).httpOptions(HttpOptions.builder()
                            .baseUrl(provider.endpoint()).headers(provider.headers())
                            .timeout(provider.requestTimeout() * 1000).build()).build())
                    .options(GoogleGenAiChatOptions.builder().model(model).build())
                    .retryTemplate(retries(provider)).observationRegistry(observations).toolCallingManager(tools).build();
            case OLLAMA -> OllamaChatModel.builder()
                    .ollamaApi(OllamaApi.builder().baseUrl(provider.endpoint()).restClientBuilder(http(provider, credential))
                            .build())
                    .options(OllamaChatOptions.builder().model(model).build())
                    .retryTemplate(retries(provider)).observationRegistry(observations).toolCallingManager(tools).build();
        };
    }

    private static OpenAiChatOptions openAi(LlmProviderSpec provider, String model, String credential) {
        var options = OpenAiChatOptions.builder().model(model).baseUrl(provider.endpoint())
                // an empty key makes Spring AI send no Authorization header
                .apiKey(credential == null ? "" : credential)
                .timeout(Duration.ofSeconds(provider.requestTimeout())).maxRetries(provider.retries())
                .proxy(proxy(provider)).customHeaders(provider.headers());
        if (provider.type() == LlmProviderSpec.Type.AZURE_OPENAI) {
            options.microsoftFoundry(true).deploymentName(model);
            if (provider.apiVersion() != null) {
                options.microsoftFoundryServiceVersion(
                        com.openai.azure.AzureOpenAIServiceVersion.fromString(provider.apiVersion()));
            }
        }
        return options.build();
    }

    private static RetryTemplate retries(LlmProviderSpec provider) {
        return new RetryTemplate(RetryPolicy.builder().maxRetries(provider.retries())
                .delay(Duration.ofMillis(500)).multiplier(2).build());
    }

    /** Never follows redirects, so a credential cannot end up at another host. */
    static RestClient.Builder http(LlmProviderSpec provider, String credential) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(provider.connectTimeout()))
                .followRedirects(HttpClient.Redirect.NEVER).build());
        requests.setReadTimeout(Duration.ofSeconds(provider.requestTimeout()));
        return RestClient.builder().requestFactory(requests).defaultHeaders(headers -> {
            provider.headers().forEach(headers::set);
            if (credential != null) {
                switch (provider.type()) {
                    case ANTHROPIC -> {
                        // as Anthropic's own client does
                        headers.setBearerAuth(credential);
                        headers.set("anthropic-version", "2026-10-21");
                    }
                    case GEMINI -> headers.set("x-goog-api-key", credential);
                    case AZURE_OPENAI -> headers.set("api-key", credential);
                    default -> headers.setBearerAuth(credential);
                }
            }
        });
    }

    private static Proxy proxy(LlmProviderSpec provider) {
        if (provider.proxyUrl() == null) {
            return null;
        }
        URI uri = URI.create(provider.proxyUrl());
        int port = uri.getPort() < 0 ? ("https".equals(uri.getScheme()) ? 443 : 80) : uri.getPort();
        return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(uri.getHost(), port));
    }

    /** The options of one model call, in the provider's own type. */
    static ChatOptions options(LlmProviderSpec provider, ModelProfileSpec profile) {
        return switch (provider.type()) {
            case OPENAI, OPENAI_COMPATIBLE, AZURE_OPENAI -> {
                var options = OpenAiChatOptions.builder().model(profile.model())
                        .temperature(profile.temperature()).topP(profile.topP())
                        .timeout(Duration.ofSeconds(provider.requestTimeout()));
                // OpenAI's newer models refuse max_tokens; other servers may not know max_completion_tokens
                yield (provider.type() == LlmProviderSpec.Type.OPENAI_COMPATIBLE
                        ? options.maxTokens(profile.maxTokens())
                        : options.maxCompletionTokens(profile.maxTokens())).build();
            }
            // no temperature and topP: Anthropic refuses them since API version 2026-10-21
            case ANTHROPIC -> AnthropicChatOptions.builder().model(profile.model())
                    .maxTokens(profile.maxTokens() == null ? 8192 : profile.maxTokens())
                    .timeout(Duration.ofSeconds(provider.requestTimeout())).build();
            case GEMINI -> GoogleGenAiChatOptions.builder().model(profile.model()).temperature(profile.temperature())
                    .topP(profile.topP()).maxOutputTokens(profile.maxTokens()).build();
            case OLLAMA -> OllamaChatOptions.builder().model(profile.model()).temperature(profile.temperature())
                    .topP(profile.topP()).numPredict(profile.maxTokens()).build();
        };
    }
}
