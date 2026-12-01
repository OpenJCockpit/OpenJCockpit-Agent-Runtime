package nl.metafactory.agentruntime.config;

import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import io.micrometer.observation.ObservationRegistry;
import nl.metafactory.agentruntime.gateway.LiteLlmGatewayAuthentication;
import nl.metafactory.common.oauth.ClientCredentialsTokens;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A LiteLLM-backed Spring AI chat model (the construction path of the coding model and of every agent model alias)
 * against a local stand-in for the gateway and for Keycloak's token endpoint: the headers every model request
 * really sends, with Keycloak authentication of the gateway off and on.
 */
class LiteLlmGatewayKeycloakAuthTest {

    private static final String VIRTUAL_KEY = "sk-test-virtual-key";
    private static final String CLIENT_SECRET = "test-client-s3cret";
    private static final String COMPLETION = """
            {"id":"chatcmpl-test","object":"chat.completion","created":1,"model":"agent-chat",
             "choices":[{"index":0,"message":{"role":"assistant","content":"pong"},"finish_reason":"stop"}],
             "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
            """;
    private static final String STREAM = """
            data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"agent-chat","choices":[{"index":0,"delta":{"role":"assistant","content":"po"},"finish_reason":null}]}

            data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"agent-chat","choices":[{"index":0,"delta":{"content":"ng"},"finish_reason":"stop"}]}

            data: [DONE]

            """;

    private final MockWebServer gateway = new MockWebServer();
    private final MockWebServer keycloak = new MockWebServer();
    private final MockWebServer elsewhere = new MockWebServer();
    private final List<RecordedRequest> modelCalls = new CopyOnWriteArrayList<>();
    private final List<RecordedRequest> tokenCalls = new CopyOnWriteArrayList<>();
    private final AtomicInteger issued = new AtomicInteger();
    private volatile Function<RecordedRequest, MockResponse> modelResponse = r -> json(COMPLETION);
    private volatile Function<Integer, MockResponse> tokenResponse =
            n -> json("{\"access_token\":\"kc-" + n + "\",\"expires_in\":300}");

    @BeforeEach
    void start() throws IOException {
        gateway.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                modelCalls.add(request);
                return modelResponse.apply(request);
            }
        });
        keycloak.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                tokenCalls.add(request);
                return tokenResponse.apply(issued.incrementAndGet());
            }
        });
        gateway.start();
        keycloak.start();
        elsewhere.start();
    }

    @AfterEach
    void stop() throws IOException {
        gateway.shutdown();
        keycloak.shutdown();
        elsewhere.shutdown();
    }

    private static MockResponse json(String body) {
        return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
    }

    private String baseUrl() {
        return gateway.url("/v1").toString();
    }

    private ClientCredentialsTokens serviceTokens(String secret) {
        return new ClientCredentialsTokens(new ClientCredentialsTokens.Config(keycloak.url("/token").toString(),
                "openjcockpit-agent-runtime", secret));
    }

    private SpringAiLlmService model(LiteLlmGatewayAuthentication authentication, String virtualKey) {
        return LiteLlmGatewayModelConfig.gatewayLlm(baseUrl(), virtualKey, "agent-chat", 5, 10,
                ObservationRegistry.NOOP, authentication);
    }

    private SpringAiLlmService enabledModel() {
        return model(LiteLlmGatewayAuthentication.of(true, serviceTokens(CLIENT_SECRET)), VIRTUAL_KEY);
    }

    private static String messages(Throwable thrown) {
        var all = new StringBuilder();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            all.append(t).append(' ');
        }
        return all.toString();
    }

    @Test
    void enabledSendsTheKeycloakTokenAndTheVirtualKeyWithAnUnchangedRequest() throws Exception {
        ChatResponse response = enabledModel().getModel().call(new Prompt("ping"));
        model(LiteLlmGatewayAuthentication.disabled(), VIRTUAL_KEY).getModel().call(new Prompt("ping"));

        assertThat(response.getResult().getOutput().getText()).isEqualTo("pong");
        assertThat(tokenCalls).singleElement().satisfies(token -> {
            assertThat(token.getMethod()).isEqualTo("POST");
            assertThat(token.getPath()).isEqualTo("/token");
            assertThat(token.getBody().readUtf8()).contains("grant_type=client_credentials",
                    "client_id=openjcockpit-agent-runtime");
        });
        assertThat(modelCalls).hasSize(2);
        RecordedRequest withAuth = modelCalls.get(0);
        RecordedRequest legacy = modelCalls.get(1);
        assertThat(withAuth.getMethod()).isEqualTo("POST");
        assertThat(withAuth.getPath()).isEqualTo("/v1/chat/completions");
        assertThat(withAuth.getHeaders().values("Authorization")).containsExactly("Bearer kc-1");
        assertThat(withAuth.getHeaders().values("x-litellm-api-key")).containsExactly("Bearer " + VIRTUAL_KEY);
        assertThat(withAuth.getHeader("Authorization")).doesNotContain("Bearer Bearer").doesNotContain(VIRTUAL_KEY);
        assertThat(withAuth.getHeader("User-Agent")).isEqualTo("spring-ai-openai");
        var mapper = JsonMapper.builder().build();
        assertThat(mapper.readTree(withAuth.getBody().readUtf8()))
                .isEqualTo(mapper.readTree(legacy.getBody().readUtf8()));
    }

    @Test
    void streamingUsesTheSameAuthenticationContract() {
        modelResponse = r -> new MockResponse().setHeader("Content-Type", "text/event-stream").setBody(STREAM);

        var chunks = enabledModel().getModel().stream(new Prompt("ping")).collectList().block(Duration.ofSeconds(20));

        assertThat(chunks).isNotEmpty();
        assertThat(modelCalls).singleElement().satisfies(call -> {
            assertThat(call.getPath()).isEqualTo("/v1/chat/completions");
            assertThat(call.getBody().readUtf8()).contains("\"stream\":true", "\"model\":\"agent-chat\"");
            assertThat(call.getHeaders().values("Authorization")).containsExactly("Bearer kc-1");
            assertThat(call.getHeaders().values("x-litellm-api-key")).containsExactly("Bearer " + VIRTUAL_KEY);
        });
    }

    @Test
    void disabledKeepsTheLegacyVirtualKeyBearerAndNeverAsksForAToken() {
        var counting = new CountingTokens(Optional.of("Bearer must-not-be-used"));

        model(LiteLlmGatewayAuthentication.of(false, counting), VIRTUAL_KEY).getModel().call(new Prompt("ping"));

        assertThat(modelCalls).singleElement().satisfies(call -> {
            assertThat(call.getHeaders().values("Authorization")).containsExactly("Bearer " + VIRTUAL_KEY);
            assertThat(call.getHeader("x-litellm-api-key")).isNull();
        });
        assertThat(counting.calls).hasValue(0);
        assertThat(tokenCalls).isEmpty();
    }

    @Test
    void aValidCachedTokenIsReused() {
        var model = enabledModel();

        model.getModel().call(new Prompt("one"));
        model.getModel().call(new Prompt("two"));

        assertThat(tokenCalls).hasSize(1);
        assertThat(modelCalls).extracting(c -> c.getHeader("Authorization")).containsExactly("Bearer kc-1", "Bearer kc-1");
    }

    @Test
    void anExpiringTokenIsRefreshedBeforeTheNextRequest() {
        // expires_in below ClientCredentialsTokens' refresh margin: every request needs a fresh token
        tokenResponse = n -> json("{\"access_token\":\"kc-" + n + "\",\"expires_in\":10}");
        var model = enabledModel();

        model.getModel().call(new Prompt("one"));
        model.getModel().call(new Prompt("two"));

        assertThat(tokenCalls).hasSize(2);
        assertThat(modelCalls).extracting(c -> c.getHeader("Authorization")).containsExactly("Bearer kc-1", "Bearer kc-2");
    }

    @Test
    void theTokenIsResolvedPerRequestNotAtConstruction() {
        var counting = new CountingTokens(Optional.of("Bearer kc-static"));
        var model = model(LiteLlmGatewayAuthentication.of(true, counting), VIRTUAL_KEY);
        assertThat(counting.calls).hasValue(0);

        model.getModel().call(new Prompt("one"));
        model.getModel().call(new Prompt("two"));

        assertThat(counting.calls).hasValue(2);
    }

    @Test
    void aMissingServiceIdentityFailsClosedWithoutCallingTheGateway() {
        var model = model(LiteLlmGatewayAuthentication.of(true, serviceTokens(" ")), VIRTUAL_KEY);

        assertThatThrownBy(() -> model.getModel().call(new Prompt("ping")))
                .satisfies(e -> assertThat(messages(e)).contains("no Keycloak service token"));
        assertThat(tokenCalls).isEmpty();
        assertThat(modelCalls).isEmpty();
    }

    @Test
    void aFailingTokenEndpointFailsClosedWithoutFallingBackToTheVirtualKey() {
        tokenResponse = n -> new MockResponse().setResponseCode(500);
        var model = enabledModel();

        assertThatThrownBy(() -> model.getModel().call(new Prompt("secret prompt")))
                .satisfies(e -> assertThat(messages(e)).contains("no Keycloak service token")
                        .doesNotContain(CLIENT_SECRET, VIRTUAL_KEY, "secret prompt"));
        assertThat(tokenCalls).isNotEmpty();
        assertThat(modelCalls).isEmpty();
    }

    @Test
    void anEmptyAccessTokenFailsClosed() {
        tokenResponse = n -> json("{\"access_token\":\"\",\"expires_in\":300}");

        assertThatThrownBy(() -> enabledModel().getModel().call(new Prompt("ping")));
        assertThat(modelCalls).isEmpty();
    }

    @Test
    void aTokenWithoutBearerValueFailsClosed() {
        var model = model(LiteLlmGatewayAuthentication.of(true, new CountingTokens(Optional.of("Bearer  "))), VIRTUAL_KEY);

        assertThatThrownBy(() -> model.getModel().call(new Prompt("ping")));
        assertThat(modelCalls).isEmpty();
    }

    @Test
    void aMissingVirtualKeyFailsClosedWithoutAskingForAToken() {
        var model = model(LiteLlmGatewayAuthentication.of(true, serviceTokens(CLIENT_SECRET)), " ");

        assertThatThrownBy(() -> model.getModel().call(new Prompt("ping")))
                .satisfies(e -> assertThat(messages(e)).contains("no LiteLLM virtual key"));
        assertThat(tokenCalls).isEmpty();
        assertThat(modelCalls).isEmpty();
    }

    @Test
    void aCrossOriginRedirectIsNotFollowedSoNoCredentialLeaves() {
        modelResponse = r -> new MockResponse().setResponseCode(307)
                .setHeader("Location", elsewhere.url("/v1/chat/completions").toString());

        assertThatThrownBy(() -> enabledModel().getModel().call(new Prompt("ping")));
        assertThat(modelCalls).hasSize(1);
        assertThat(elsewhere.getRequestCount()).isZero();
    }

    @Test
    void aRedirectToASignInPageIsNotFollowedEither() {
        modelResponse = r -> new MockResponse().setResponseCode(302)
                .setHeader("Location", elsewhere.url("/realms/cockpit/protocol/openid-connect/auth").toString());

        assertThatThrownBy(() -> enabledModel().getModel().call(new Prompt("ping")));
        assertThat(elsewhere.getRequestCount()).isZero();
    }

    @Test
    void anUpstreamUnauthorizedIsReportedWithoutRetryingWithoutTheToken() {
        modelResponse = r -> new MockResponse().setResponseCode(401).setBody("{}");

        assertThatThrownBy(() -> enabledModel().getModel().call(new Prompt("ping")));
        assertThat(modelCalls).singleElement()
                .satisfies(call -> assertThat(call.getHeader("Authorization")).isEqualTo("Bearer kc-1"));
    }

    @Test
    void theStringFormsCarryNoSecret() {
        var authentication = LiteLlmGatewayAuthentication.of(true, serviceTokens(CLIENT_SECRET));

        assertThat(authentication.toString()).doesNotContain(CLIENT_SECRET)
                .contains("keycloakAuthEnabled=true", "serviceIdentityConfigured=true");
    }

    /** A token provider that counts its calls and hands out a fixed (or no) authorization. */
    static final class CountingTokens extends ClientCredentialsTokens {
        final AtomicInteger calls = new AtomicInteger();
        private final Optional<String> authorization;

        CountingTokens(Optional<String> authorization) {
            super(new ClientCredentialsTokens.Config(null, null, null));
            this.authorization = authorization;
        }

        @Override
        public boolean configured() {
            return authorization.isPresent();
        }

        @Override
        public synchronized Optional<String> authorization() {
            calls.incrementAndGet();
            return authorization;
        }
    }
}
