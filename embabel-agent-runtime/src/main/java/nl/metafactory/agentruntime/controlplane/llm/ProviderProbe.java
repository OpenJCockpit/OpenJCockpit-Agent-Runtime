package nl.metafactory.agentruntime.controlplane.llm;

import nl.metafactory.agentruntime.controlplane.resource.ResourceDocument;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.StreamSupport;

/** Asks a provider for its models, which tests the address and the credential without paying for a completion. */
public class ProviderProbe {

    private static final Logger log = LoggerFactory.getLogger(ProviderProbe.class);

    /** @param error why it failed, or null */
    public record Result(boolean ok, List<String> models, String error, Instant checkedAt) {
    }

    private final SecretResolver secrets;
    private final Clock clock;
    private final Map<String, Result> latest = new ConcurrentHashMap<>();

    public ProviderProbe(SecretResolver secrets, Clock clock) {
        this.secrets = secrets;
        this.clock = clock;
    }

    /** The results of the checks since the runtime started, by provider. */
    public Map<String, Result> latest() {
        return Map.copyOf(latest);
    }

    public Result check(ResourceDocument document) {
        var provider = document.spec(LlmProviderSpec.class);
        Result result;
        try {
            var body = ChatModels.http(provider, secrets.resolve(provider.credentialRef())).build()
                    .get().uri(provider.endpoint() + path(provider)).retrieve().body(JsonNode.class);
            result = new Result(true, models(body), null, clock.instant());
        } catch (SecretResolver.SecretUnavailableException e) {
            result = new Result(false, List.of(), e.getMessage(), clock.instant());
        } catch (RestClientResponseException e) {
            result = new Result(false, List.of(), "the provider answered HTTP " + e.getStatusCode().value(), clock.instant());
        } catch (RuntimeException e) {
            log.warn("llm.provider.unreachable provider={} error={}", document.id(), e.getClass().getSimpleName());
            result = new Result(false, List.of(), "the provider could not be reached", clock.instant());
        }
        latest.put(document.id(), result);
        return result;
    }

    private static String path(LlmProviderSpec provider) {
        return switch (provider.type()) {
            case OPENAI, OPENAI_COMPATIBLE -> "/models";
            case ANTHROPIC -> "/v1/models?limit=1000";
            case GEMINI -> "/v1beta/models?pageSize=1000";
            case OLLAMA -> "/api/tags";
            case AZURE_OPENAI -> "/openai/models?api-version="
                    + (provider.apiVersion() == null ? "2024-10-21" : provider.apiVersion());
        };
    }

    /** {@code data[].id} (OpenAI, Anthropic, Azure) or {@code models[].name} (Gemini, Ollama). */
    private static List<String> models(JsonNode body) {
        JsonNode list = body.path(body.has("data") ? "data" : "models");
        return StreamSupport.stream(list.spliterator(), false)
                .map(model -> model.path(model.has("id") ? "id" : "name").asString(""))
                .map(name -> name.startsWith("models/") ? name.substring("models/".length()) : name)
                .filter(name -> !name.isBlank()).sorted().toList();
    }
}
