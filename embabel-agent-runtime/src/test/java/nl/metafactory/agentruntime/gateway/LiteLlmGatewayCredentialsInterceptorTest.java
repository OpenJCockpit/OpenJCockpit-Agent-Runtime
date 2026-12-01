package nl.metafactory.agentruntime.gateway;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The gateway credentials only ever go to the configured gateway origin. */
class LiteLlmGatewayCredentialsInterceptorTest {

    private final MockWebServer gateway = new MockWebServer();
    private final MockWebServer other = new MockWebServer();
    private final AtomicInteger tokenRequests = new AtomicInteger();

    @BeforeEach
    void start() throws IOException {
        gateway.start();
        other.start();
    }

    @AfterEach
    void stop() throws IOException {
        gateway.shutdown();
        other.shutdown();
    }

    private OkHttpClient client(String baseUrl) {
        return new OkHttpClient.Builder().addInterceptor(new LiteLlmGatewayCredentialsInterceptor(baseUrl, "sk-vk", () -> {
            tokenRequests.incrementAndGet();
            return "Bearer kc";
        })).build();
    }

    @Test
    void theConfiguredGatewayOriginGetsBothCredentials() throws Exception {
        gateway.enqueue(new MockResponse().setBody("{}"));

        try (var response = client(gateway.url("/v1").toString())
                .newCall(new Request.Builder().url(gateway.url("/v1/models")).header("Authorization", "Bearer sk-vk").build())
                .execute()) {
            assertThat(response.code()).isEqualTo(200);
        }

        var recorded = gateway.takeRequest();
        assertThat(recorded.getHeaders().values("Authorization")).containsExactly("Bearer kc");
        assertThat(recorded.getHeaders().values("x-litellm-api-key")).containsExactly("Bearer sk-vk");
    }

    @Test
    void anotherOriginIsRefusedBeforeAnyTokenIsFetchedOrAnythingIsSent() {
        var client = client(gateway.url("/v1").toString());

        assertThatThrownBy(() -> client.newCall(new Request.Builder().url(other.url("/v1/chat/completions")).build()).execute())
                .isInstanceOf(IOException.class).hasMessageContaining("not addressed to the LiteLLM gateway");
        assertThat(other.getRequestCount()).isZero();
        assertThat(tokenRequests).hasValue(0);
    }

    @Test
    void theSameHostOnAnotherSchemeOrPortIsAnotherOrigin() {
        var client = client("https://" + gateway.getHostName() + ":" + gateway.getPort() + "/v1");

        assertThatThrownBy(() -> client.newCall(new Request.Builder().url(gateway.url("/v1/models")).build()).execute())
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> client(other.url("/v1").toString())
                .newCall(new Request.Builder().url(gateway.url("/v1/models")).build()).execute())
                .isInstanceOf(IOException.class);
        assertThat(gateway.getRequestCount()).isZero();
    }

    @Test
    void anInvalidGatewayUrlRefusesEveryRequest() {
        assertThatThrownBy(() -> client("not a url")
                .newCall(new Request.Builder().url(gateway.url("/v1/models")).build()).execute())
                .isInstanceOf(IOException.class);
        assertThat(gateway.getRequestCount()).isZero();
    }
}
