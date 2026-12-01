package nl.metafactory.agentruntime.gateway;

import nl.metafactory.common.oauth.ClientCredentialsTokens;
import org.springframework.ai.openai.OpenAiChatModel;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * How the runtime authenticates to the LiteLLM gateway.
 *
 * <p>Disabled (the default): LiteLLM is reached directly and the virtual key is the only credential, exactly as
 * before. Enabled: the gateway sits behind a proxy that authenticates callers with Keycloak (OAuth2 Proxy), so every
 * request carries the runtime's own service token in {@code Authorization: Bearer <token>} and the virtual key in
 * {@code x-litellm-api-key: Bearer <key>}. The service token comes from the runtime's single service identity
 * ({@code openjcockpit.agent-service.*}), whose {@link ClientCredentialsTokens} caches and refreshes it; it is asked
 * for on every request, never captured at startup.
 *
 * <p>Enabled fails closed: without a service identity, a usable token or a virtual key the request is refused
 * before it leaves the JVM. There is no fallback to the virtual key alone, nor to any other credential.
 */
public final class LiteLlmGatewayAuthentication {

    private static final String BEARER = "Bearer ";

    private final boolean keycloakAuthEnabled;
    private final ClientCredentialsTokens serviceTokens;

    private LiteLlmGatewayAuthentication(boolean keycloakAuthEnabled, ClientCredentialsTokens serviceTokens) {
        this.keycloakAuthEnabled = keycloakAuthEnabled;
        this.serviceTokens = serviceTokens;
    }

    /** Virtual key only (LiteLLM reached directly). */
    public static LiteLlmGatewayAuthentication disabled() {
        return new LiteLlmGatewayAuthentication(false, null);
    }

    /** Keycloak authentication of the gateway when {@code enabled}, with the runtime's service identity. */
    public static LiteLlmGatewayAuthentication of(boolean enabled, ClientCredentialsTokens serviceTokens) {
        return enabled ? new LiteLlmGatewayAuthentication(true, Objects.requireNonNull(serviceTokens, "serviceTokens"))
                : disabled();
    }

    public boolean keycloakAuthEnabled() {
        return keycloakAuthEnabled;
    }

    /** Whether the service identity is configured (meaningful when enabled; for startup logging). */
    public boolean serviceIdentityConfigured() {
        return serviceTokens != null && serviceTokens.configured();
    }

    /**
     * The {@code Authorization} value of the runtime's service identity ({@code Bearer <token>}, already prefixed),
     * resolved now. Throws when no service identity is configured or the token endpoint yields no usable token.
     */
    String serviceAuthorization() {
        if (!keycloakAuthEnabled) {
            throw new IllegalStateException("Keycloak authentication of the LiteLLM gateway is disabled");
        }
        String authorization = serviceTokens.authorization()
                .orElseThrow(() -> new IllegalStateException("no Keycloak service identity configured"));
        if (!authorization.startsWith(BEARER) || authorization.substring(BEARER.length()).isBlank()) {
            throw new IllegalStateException("Keycloak service token is not a bearer token");
        }
        return authorization;
    }

    /**
     * The {@code Authorization} of every MCP call ({@code LiteLlmMcpToolClient.Config}): none when disabled (only
     * the virtual key is sent); otherwise the service token, resolved per call. A failure to obtain it throws, so
     * the MCP client refuses the call instead of sending it without a token.
     */
    public Supplier<Optional<String>> mcpAuthorization() {
        if (!keycloakAuthEnabled) {
            return Optional::empty;
        }
        return () -> Optional.of(serviceAuthorization());
    }

    /**
     * The api key the OpenAI SDK itself is given for a gateway model. Disabled: the virtual key, which the SDK sends
     * as {@code Authorization: Bearer <key>} (unchanged legacy behaviour). Enabled: empty, which puts Spring AI in
     * no-auth mode (its own {@code Authorization} is stripped), so the virtual key never reaches the
     * {@code Authorization} header; {@link LiteLlmGatewayCredentialsInterceptor} sets both headers instead.
     */
    public String sdkApiKey(String virtualKey) {
        return keycloakAuthEnabled ? "" : virtualKey;
    }

    /**
     * Registers the gateway credentials on a LiteLLM-backed chat model (its synchronous and its streaming client).
     * Restricted to the origin of {@code baseUrl}. No-op when disabled. Never use this for a model that does not
     * talk to the trusted LiteLLM gateway.
     */
    public void applyTo(OpenAiChatModel.Builder chatModel, String baseUrl, String virtualKey) {
        if (!keycloakAuthEnabled) {
            return;
        }
        var interceptor = new LiteLlmGatewayCredentialsInterceptor(baseUrl, virtualKey, this::serviceAuthorization);
        chatModel.httpClientBuilderCustomizer(http -> http.interceptor(interceptor));
    }

    @Override
    public String toString() {
        return "LiteLlmGatewayAuthentication[keycloakAuthEnabled=" + keycloakAuthEnabled
                + ", serviceIdentityConfigured=" + serviceIdentityConfigured() + "]";
    }
}
