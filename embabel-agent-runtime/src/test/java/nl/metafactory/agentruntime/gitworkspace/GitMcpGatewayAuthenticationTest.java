package nl.metafactory.agentruntime.gitworkspace;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import nl.metafactory.common.mcp.GitMcpGateway;
import nl.metafactory.common.mcp.LiteLlmMcpToolClient;
import nl.metafactory.common.oauth.ClientCredentialsTokens;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The runtime's {@link GitMcpGateway} bean against a local stand-in for the gateway (and for Keycloak's token
 * endpoint): the headers and body every git MCP call really sends, with Keycloak authentication of the gateway off
 * and on. Ported from OpenJCockpit's ai-control {@code GitWorkspaceConfigTest}.
 */
class GitMcpGatewayAuthenticationTest {

    private static final String REPO = "https://github.com/acme/demo.git";
    private static final String SERVER_ID = "1f769216-90a5-42db-9a61-35fd9325ff12";
    private static final String OK = "{\"content\":[{\"type\":\"text\",\"text\":"
            + "\"{\\\"success\\\":true,\\\"message\\\":\\\"ok\\\",\\\"branch\\\":\\\"b\\\",\\\"commitHash\\\":null}\"}],"
            + "\"isError\":false}";

    record Captured(String path, List<String> authorization, String apiKey, String body) {
    }

    private HttpServer server;
    private final List<Captured> mcpCalls = new CopyOnWriteArrayList<>();
    private final AtomicInteger tokenRequests = new AtomicInteger();
    private final AtomicReference<String> mcpResponse = new AtomicReference<>(OK);
    private final AtomicInteger mcpStatus = new AtomicInteger(200);
    private String baseUrl;

    @BeforeEach
    void startGateway() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp-rest/tools/call", exchange -> {
            mcpCalls.add(new Captured(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getOrDefault("Authorization", List.of()),
                    exchange.getRequestHeaders().getFirst("x-litellm-api-key"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            respond(exchange, mcpStatus.get(), mcpResponse.get());
        });
        server.createContext("/token", exchange -> {
            int n = tokenRequests.incrementAndGet();
            respond(exchange, 200, "{\"access_token\":\"kc-" + n + "\",\"expires_in\":300}");
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @AfterEach
    void stopGateway() {
        server.stop(0);
    }

    private GitWorkspaceProperties properties(boolean keycloakAuth) {
        var properties = new GitWorkspaceProperties();
        properties.setGatewayBaseUrl(baseUrl);
        properties.setGatewayApiKey("test-litellm-key");
        properties.setServerId(SERVER_ID);
        properties.setTimeout(Duration.ofSeconds(5));
        properties.setGatewayKeycloakAuthEnabled(keycloakAuth);
        return properties;
    }

    /** A token provider that counts its calls and hands out a fixed (or no) authorization. */
    private static final class CountingTokens extends ClientCredentialsTokens {
        final AtomicInteger calls = new AtomicInteger();
        private final Optional<String> authorization;

        CountingTokens(Optional<String> authorization) {
            super(new ClientCredentialsTokens.Config(null, null, null));
            this.authorization = authorization;
        }

        @Override
        public synchronized Optional<String> authorization() {
            calls.incrementAndGet();
            return authorization;
        }
    }

    private GitMcpGateway gateway(GitWorkspaceProperties properties, ClientCredentialsTokens tokens) {
        return new GitWorkspaceTools().agentGitMcpGateway(properties, tokens);
    }

    @Test
    void disabledSendsOnlyTheVirtualKeyAndNeverAsksForAToken() {
        var tokens = new CountingTokens(Optional.of("Bearer test-keycloak-token"));

        var result = gateway(properties(false), tokens).createBranch(REPO, "main", "b", "ws-1");

        assertThat(result.success()).isTrue();
        assertThat(mcpCalls).singleElement().satisfies(call -> {
            assertThat(call.apiKey()).isEqualTo("Bearer test-litellm-key");
            assertThat(call.authorization()).isEmpty();
        });
        assertThat(tokens.calls).hasValue(0);
    }

    @Test
    void enabledSendsTheKeycloakTokenAndTheVirtualKeyWithAnUnchangedRequest() {
        var tokens = new CountingTokens(Optional.of("Bearer test-keycloak-token"));

        gateway(properties(true), tokens).listFiles(REPO, "docs", "ws-1");
        gateway(properties(false), tokens).listFiles(REPO, "docs", "ws-1");

        assertThat(mcpCalls).hasSize(2);
        var withAuth = mcpCalls.get(0);
        var without = mcpCalls.get(1);
        assertThat(withAuth.authorization()).containsExactly("Bearer test-keycloak-token");
        assertThat(withAuth.apiKey()).isEqualTo("Bearer test-litellm-key");
        assertThat(withAuth.path()).isEqualTo("/mcp-rest/tools/call");
        assertThat(withAuth.body()).isEqualTo(without.body())
                .contains("\"server_id\":\"" + SERVER_ID + "\"", "\"name\":\"git_list_files\"",
                        "\"subdirectory\":\"docs\"", "\"workspaceKey\":\"ws-1\"");
    }

    @Test
    void everyGitToolOfTheGatewayCarriesTheToken() {
        var tokens = new CountingTokens(Optional.of("Bearer test-keycloak-token"));
        var gateway = gateway(properties(true), tokens);

        gateway.createBranch(REPO, "main", "b", "ws-1");
        gateway.readFile(REPO, "a.txt", "ws-1");
        gateway.listFiles(REPO, "", "ws-1");
        gateway.writeFile(REPO, "a.txt", "x", "ws-1");
        gateway.commit(REPO, "msg", "n", "n@example.org", "ws-1");
        gateway.push(REPO, "b", "ws-1");

        assertThat(mcpCalls).hasSize(6).allSatisfy(call -> {
            assertThat(call.authorization()).containsExactly("Bearer test-keycloak-token");
            assertThat(call.apiKey()).isEqualTo("Bearer test-litellm-key");
        });
    }

    @Test
    void enabledWithoutAServiceIdentityFailsClosedWithoutCallingTheGateway() {
        var tokens = new CountingTokens(Optional.empty());

        assertThatThrownBy(() -> gateway(properties(true), tokens).createBranch(REPO, "main", "b", "ws-1"))
                .isInstanceOf(LiteLlmMcpToolClient.McpCallException.class)
                .hasMessageContaining("git_create_branch")
                .hasMessageContaining("no Keycloak token")
                .hasMessageNotContaining("test-litellm-key");
        assertThat(mcpCalls).isEmpty();
    }

    @Test
    void aFailingTokenEndpointFailsClosedWithoutLeakingTheSecret() {
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config(
                baseUrl + "/missing-token-endpoint", "openjcockpit-agent-runtime", "s3cret"));

        assertThatThrownBy(() -> gateway(properties(true), tokens).createBranch(REPO, "main", "b", "ws-1"))
                .isInstanceOf(LiteLlmMcpToolClient.McpCallException.class)
                .hasMessageContaining("no Keycloak token")
                .hasMessageNotContaining("s3cret")
                .hasMessageNotContaining("test-litellm-key");
        assertThat(mcpCalls).isEmpty();
    }

    @Test
    void anEmptyBearerFromTheProviderFailsClosed() {
        var tokens = new CountingTokens(Optional.of("Bearer "));

        assertThatThrownBy(() -> gateway(properties(true), tokens).push(REPO, "b", "ws-1"))
                .isInstanceOf(LiteLlmMcpToolClient.McpCallException.class);
        assertThat(mcpCalls).isEmpty();
    }

    @Test
    void aMissingVirtualKeyFailsClosedInBothModes() {
        var tokens = new CountingTokens(Optional.of("Bearer test-keycloak-token"));
        for (boolean keycloak : new boolean[]{true, false}) {
            var properties = properties(keycloak);
            properties.setGatewayApiKey("");

            assertThatThrownBy(() -> gateway(properties, tokens).push(REPO, "b", "ws-1"))
                    .isInstanceOf(LiteLlmMcpToolClient.McpCallException.class)
                    .hasMessageContaining("not configured");
        }
        assertThat(mcpCalls).isEmpty();
        assertThat(tokens.calls).hasValue(0);
    }

    @Test
    void theAuthorizationIsAskedForOnEveryCallNotOnceAtStartup() {
        var tokens = new CountingTokens(Optional.of("Bearer test-keycloak-token"));
        var gateway = gateway(properties(true), tokens);
        assertThat(tokens.calls).hasValue(0);

        gateway.push(REPO, "b", "ws-1");
        gateway.push(REPO, "b", "ws-1");

        assertThat(tokens.calls).hasValue(2);
    }

    @Test
    void theRuntimesSharedTokenProviderKeepsCachingItsToken() {
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config(
                baseUrl + "/token", "openjcockpit-agent-runtime", "s3cret"));
        var gateway = gateway(properties(true), tokens);

        gateway.push(REPO, "b", "ws-1");
        gateway.push(REPO, "b", "ws-1");

        assertThat(tokenRequests).hasValue(1);
        assertThat(mcpCalls).extracting(Captured::authorization)
                .containsExactly(List.of("Bearer kc-1"), List.of("Bearer kc-1"));
    }

    @Test
    void toolErrorsAndHttpFailuresAreStillReportedAsBefore() {
        var gateway = gateway(properties(true), new CountingTokens(Optional.of("Bearer test-keycloak-token")));

        mcpResponse.set("{\"content\":[{\"type\":\"text\",\"text\":\"denied by policy\"}],\"isError\":true}");
        assertThatThrownBy(() -> gateway.push(REPO, "b", "ws-1"))
                .isInstanceOf(LiteLlmMcpToolClient.McpCallException.class).hasMessageContaining("returned an error");

        mcpStatus.set(401);
        mcpResponse.set("{}");
        assertThatThrownBy(() -> gateway.push(REPO, "b", "ws-1"))
                .isInstanceOf(LiteLlmMcpToolClient.McpCallException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageNotContaining("test-keycloak-token");
    }

    @Test
    void thePropertiesStringFormHidesTheVirtualKey() {
        assertThat(properties(true).toString()).doesNotContain("test-litellm-key")
                .contains("gatewayKeycloakAuthEnabled=true", SERVER_ID);
    }
}
