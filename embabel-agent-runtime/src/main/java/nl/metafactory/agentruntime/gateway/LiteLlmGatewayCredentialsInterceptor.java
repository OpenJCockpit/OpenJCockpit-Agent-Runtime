package nl.metafactory.agentruntime.gateway;

import nl.metafactory.common.mcp.LiteLlmMcpToolClient;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * OkHttp interceptor of a LiteLLM-backed Spring AI chat model ({@code SpringAiOpenAiHttpClient}) for Keycloak
 * authentication of the gateway. It runs after the SDK has built the request, so it sees (and replaces) every
 * SDK-generated header:
 * <ul>
 *   <li>{@code Authorization: Bearer <Keycloak service token>}, resolved per request (exactly one header);</li>
 *   <li>{@code x-litellm-api-key: Bearer <virtual key>}.</li>
 * </ul>
 * Fails closed with an {@link IOException} (nothing is sent) when the request is not addressed to the configured
 * gateway origin, the virtual key is missing or no usable service token is available.
 *
 * <p>The request is executed by this interceptor itself on a client that never follows redirects: OkHttp only
 * strips {@code Authorization} on a cross-host redirect, so a followed redirect (e.g. an OAuth2 Proxy sign-in
 * redirect to Keycloak) would hand the virtual key to another origin. A 3xx is returned to the SDK as an error
 * instead. Timeouts of the SDK call are carried over. Header values and bodies are never logged.
 */
final class LiteLlmGatewayCredentialsInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(LiteLlmGatewayCredentialsInterceptor.class);

    /** Shared connection pool for all gateway models; redirects are never followed. */
    private static final OkHttpClient NO_REDIRECTS = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build();

    private final HttpUrl trustedOrigin;
    private final String virtualKey;
    private final Supplier<String> serviceAuthorization;

    LiteLlmGatewayCredentialsInterceptor(String gatewayBaseUrl, String virtualKey, Supplier<String> serviceAuthorization) {
        this.trustedOrigin = gatewayBaseUrl == null ? null : HttpUrl.parse(gatewayBaseUrl.strip());
        this.virtualKey = virtualKey;
        this.serviceAuthorization = serviceAuthorization;
        if (trustedOrigin == null) {
            log.warn("litellm.gateway.auth.misconfigured reason=invalid-base-url: every model call will be refused");
        }
        if (virtualKey == null || virtualKey.isBlank()) {
            log.warn("litellm.gateway.auth.misconfigured reason=missing-virtual-key: every model call will be refused");
        }
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();
        if (!isTrustedOrigin(request.url())) {
            log.warn("litellm.gateway.auth.refused reason=untrusted-origin host={}", request.url().host());
            throw new GatewayAuthenticationException("refused: request is not addressed to the LiteLLM gateway");
        }
        if (virtualKey == null || virtualKey.isBlank()) {
            log.warn("litellm.gateway.auth.refused reason=missing-virtual-key");
            throw new GatewayAuthenticationException("refused: no LiteLLM virtual key configured");
        }
        String authorization;
        try {
            authorization = serviceAuthorization.get();
        } catch (RuntimeException e) {
            log.warn("litellm.gateway.auth.refused reason=token-unavailable error={}", e.getClass().getSimpleName());
            throw new GatewayAuthenticationException("refused: no Keycloak service token ("
                    + e.getClass().getSimpleName() + ")");
        }
        Request authenticated = request.newBuilder()
                .header("Authorization", authorization)
                .header(LiteLlmMcpToolClient.API_KEY_HEADER, "Bearer " + virtualKey)
                .build();
        return NO_REDIRECTS.newBuilder()
                .connectTimeout(chain.connectTimeoutMillis(), TimeUnit.MILLISECONDS)
                .readTimeout(chain.readTimeoutMillis(), TimeUnit.MILLISECONDS)
                .writeTimeout(chain.writeTimeoutMillis(), TimeUnit.MILLISECONDS)
                .callTimeout(chain.call().timeout().timeoutNanos(), TimeUnit.NANOSECONDS)
                .build()
                .newCall(authenticated)
                .execute();
    }

    private boolean isTrustedOrigin(HttpUrl url) {
        return trustedOrigin != null
                && trustedOrigin.scheme().equals(url.scheme())
                && trustedOrigin.host().equalsIgnoreCase(url.host())
                && trustedOrigin.port() == url.port();
    }

    /** The request was refused before it was sent. Never carries a credential. */
    static final class GatewayAuthenticationException extends IOException {
        GatewayAuthenticationException(String message) {
            super("LiteLLM gateway " + message);
        }
    }
}
