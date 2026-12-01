package nl.metafactory.common.mcp;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiteLlmMcpToolClientTest {

    private final MockWebServer server = new MockWebServer();
    private final MockWebServer elsewhere = new MockWebServer();

    @BeforeEach
    void start() throws IOException {
        server.start();
        elsewhere.start();
    }

    @AfterEach
    void stop() throws IOException {
        server.shutdown();
        elsewhere.shutdown();
    }

    private LiteLlmMcpToolClient client(java.util.function.Supplier<Optional<String>> authorization) {
        return new LiteLlmMcpToolClient(new LiteLlmMcpToolClient.Config(server.url("/").toString(), "sk-vk", "git",
                Duration.ofSeconds(5), authorization));
    }

    @Test
    void withoutAnAuthorizationOnlyTheVirtualKeyIsSent() throws Exception {
        server.enqueue(new MockResponse().setBody("{\"content\":[{\"type\":\"text\",\"text\":\"a\"},"
                + "{\"type\":\"image\"},{\"type\":\"text\",\"text\":\"b\"}],\"isError\":false}"));

        var result = new LiteLlmMcpToolClient(new LiteLlmMcpToolClient.Config(server.url("/").toString(), "sk-vk", "git",
                Duration.ofSeconds(5))).call("git_read_file", Map.of("path", "a.md"));

        assertThat(result).isEqualTo(new LiteLlmMcpToolClient.ToolResult(false, "a\nb"));
        var recorded = server.takeRequest();
        assertThat(recorded.getPath()).isEqualTo("/mcp-rest/tools/call");
        assertThat(recorded.getHeader("Authorization")).isNull();
        assertThat(recorded.getHeader("x-litellm-api-key")).isEqualTo("Bearer sk-vk");
        assertThat(recorded.getBody().readUtf8()).contains("\"server_id\":\"git\"", "\"name\":\"git_read_file\"",
                "\"arguments\":{\"path\":\"a.md\"}");
    }

    @Test
    void theSuppliedAuthorizationIsTheOnlyAuthorizationHeader() throws Exception {
        server.enqueue(new MockResponse().setBody("{\"content\":[],\"isError\":true}"));

        var result = client(() -> Optional.of("Bearer kc")).call("git_push", Map.of());

        assertThat(result.error()).isTrue();
        var recorded = server.takeRequest();
        assertThat(recorded.getHeaders().values("Authorization")).containsExactly("Bearer kc");
        assertThat(recorded.getHeader("x-litellm-api-key")).isEqualTo("Bearer sk-vk");
    }

    @Test
    void aFailingAuthorizationSupplierSendsNothing() {
        assertThatThrownBy(() -> client(() -> {
            throw new IllegalStateException("token endpoint down");
        }).call("git_push", Map.of()))
                .isInstanceOf(LiteLlmMcpToolClient.McpCallException.class)
                .hasMessageContaining("no Keycloak token (IllegalStateException)")
                .hasMessageNotContaining("sk-vk");
        assertThat(server.getRequestCount()).isZero();
    }

    @Test
    void redirectsAreNotFollowed() {
        server.enqueue(new MockResponse().setResponseCode(307).setHeader("Location", elsewhere.url("/mcp-rest/tools/call")));

        var result = client(() -> Optional.of("Bearer kc")).call("git_push", Map.of());

        // the 3xx itself carries no tool content (GitMcpGateway rejects it as "no JSON result")
        assertThat(result.text()).isEmpty();
        assertThat(server.getRequestCount()).isEqualTo(1);
        assertThat(elsewhere.getRequestCount()).isZero();
    }

    @Test
    void theConfigStringFormHidesTheVirtualKey() {
        assertThat(new LiteLlmMcpToolClient.Config("http://x", "sk-vk", "git", null).toString()).doesNotContain("sk-vk");
    }
}
