package nl.metafactory.agentruntime.controlplane.spec;

import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;

import java.util.List;
import java.util.Map;

/**
 * An LLM provider or gateway.
 *
 * @param apiVersion Azure OpenAI only
 * @param maxRetries retries of one model call by the provider's client
 * @param proxyUrl   HTTP proxy, for OpenAI, Azure, OpenAI-compatible and Anthropic
 */
public record LlmProviderSpec(Type type, String baseUrl, String credentialRef, String apiVersion,
                              Map<String, String> headers, Integer connectTimeoutSeconds, Integer requestTimeoutSeconds,
                              Integer maxRetries, String proxyUrl) implements ResourceSpec {

    public enum Type {
        OPENAI("https://api.openai.com/v1", true, true),
        ANTHROPIC("https://api.anthropic.com", true, true),
        AZURE_OPENAI(null, true, true),
        GEMINI("https://generativelanguage.googleapis.com", true, false),
        OLLAMA("http://localhost:11434", false, false),
        OPENAI_COMPATIBLE(null, false, true);

        private final String defaultBaseUrl;
        private final boolean needsCredential;
        private final boolean supportsProxy;

        Type(String defaultBaseUrl, boolean needsCredential, boolean supportsProxy) {
            this.defaultBaseUrl = defaultBaseUrl;
            this.needsCredential = needsCredential;
            this.supportsProxy = supportsProxy;
        }
    }

    public LlmProviderSpec {
        headers = ResourceSpec.map(headers);
    }

    @Override
    public void validate() {
        ResourceSpec.required(type, "type");
        if (baseUrl != null || type.defaultBaseUrl == null) {
            ResourceSpec.httpUrl(baseUrl, "baseUrl");
        }
        if (type.needsCredential) {
            ResourceSpec.required(credentialRef, "credentialRef");
        }
        ResourceSpec.slug(credentialRef, "credentialRef");
        ResourceSpec.headers(headers);
        ResourceSpec.positive(connectTimeoutSeconds, "connectTimeoutSeconds");
        ResourceSpec.positive(requestTimeoutSeconds, "requestTimeoutSeconds");
        ResourceSpec.require(maxRetries == null || maxRetries >= 0 && maxRetries <= 10, "maxRetries must be 0 to 10");
        if (proxyUrl != null) {
            ResourceSpec.httpUrl(proxyUrl, "proxyUrl");
            ResourceSpec.require(type.supportsProxy, "proxyUrl is not supported for " + type);
        }
    }

    @Override
    public List<Reference> references() {
        return ResourceSpec.reference(ResourceKind.SECRET, credentialRef);
    }

    /** Without a trailing slash. */
    public String endpoint() {
        return (baseUrl == null ? type.defaultBaseUrl : baseUrl).replaceAll("/+$", "");
    }

    public int connectTimeout() {
        return connectTimeoutSeconds == null ? 45 : connectTimeoutSeconds;
    }

    public int requestTimeout() {
        return requestTimeoutSeconds == null ? 600 : requestTimeoutSeconds;
    }

    public int retries() {
        return maxRetries == null ? 0 : maxRetries;
    }
}
