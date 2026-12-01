package nl.metafactory.agentruntime.gateway;

import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import nl.metafactory.common.mcp.GitMcpGateway;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real application configuration (environment variable names included) with both gateway switches on: every
 * LiteLLM-backed path of the runtime -- the coding model, each agent model alias and the git MCP gateway -- sends the
 * runtime's own Keycloak service token plus the virtual key, from one shared token cache.
 */
@SpringBootTest(webEnvironment = WebEnvironment.MOCK, properties = {
        "spring.config.location=file:src/main/resources/",
        "AGENT_DEFINITIONS_LOCAL_ROOT=agent-definitions",
        "LITELLM_LLM_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_MCP_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_VIRTUAL_KEY=sk-boot-virtual-key",
        "AGENT_RUNTIME_CLIENT_SECRET=boot-client-secret",
        "GIT_WORKSPACE_GIT_MCP_SERVER_ID=1f769216-90a5-42db-9a61-35fd9325ff12",
        "OPENAI_API_KEY=sk-openai-test"
})
@ActiveProfiles("local")
class GatewayKeycloakAuthBootTest {

    static final MockWebServer GATEWAY = new MockWebServer();
    static final MockWebServer KEYCLOAK = new MockWebServer();
    static final List<RecordedRequest> GATEWAY_CALLS = new CopyOnWriteArrayList<>();
    static final List<RecordedRequest> TOKEN_CALLS = new CopyOnWriteArrayList<>();
    static final AtomicInteger ISSUED = new AtomicInteger();

    static {
        GATEWAY.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                GATEWAY_CALLS.add(request);
                if ("/mcp-rest/tools/call".equals(request.getPath())) {
                    return json("{\"content\":[{\"type\":\"text\",\"text\":"
                            + "\"{\\\"success\\\":true,\\\"message\\\":\\\"ok\\\",\\\"files\\\":[\\\"a.md\\\"]}\"}],"
                            + "\"isError\":false}");
                }
                return json("""
                        {"id":"c","object":"chat.completion","created":1,"model":"m",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"pong"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}""");
            }
        });
        KEYCLOAK.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                TOKEN_CALLS.add(request);
                return json("{\"access_token\":\"kc-" + ISSUED.incrementAndGet() + "\",\"expires_in\":300}");
            }
        });
        try {
            GATEWAY.start();
            KEYCLOAK.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MockResponse json(String body) {
        return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
    }

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        String root = GATEWAY.url("/").toString().replaceAll("/$", "");
        registry.add("LITELLM_BASE_URL", () -> root + "/v1");
        registry.add("LITELLM_PROXY_URL", () -> root);
        registry.add("AGENT_RUNTIME_TOKEN_URL", () -> KEYCLOAK.url("/realms/cockpit/protocol/openid-connect/token").toString());
    }

    @AfterAll
    static void stop() throws IOException {
        GATEWAY.shutdown();
        KEYCLOAK.shutdown();
    }

    @Autowired ApplicationContext context;

    @Test
    void everyLiteLlmPathSendsTheSharedServiceTokenAndTheVirtualKey() {
        GATEWAY_CALLS.clear();
        for (String llm : new String[]{"agentGatewayLlm-agent-chat", "agentGatewayLlm-customer-chat", "litellmCodingLlm"}) {
            var response = context.getBean(llm, SpringAiLlmService.class).getModel().call(new Prompt("ping"));
            assertThat(response.getResult().getOutput().getText()).isEqualTo("pong");
        }
        var listed = context.getBean("agentGitMcpGateway", GitMcpGateway.class)
                .listFiles("https://github.com/acme/demo.git", null, "ws-1");
        assertThat(listed.success()).isTrue();

        assertThat(GATEWAY_CALLS).hasSize(4).allSatisfy(call -> {
            assertThat(call.getHeaders().values("Authorization")).containsExactly("Bearer kc-1");
            assertThat(call.getHeaders().values("x-litellm-api-key")).containsExactly("Bearer sk-boot-virtual-key");
        });
        assertThat(GATEWAY_CALLS).extracting(RecordedRequest::getPath).containsExactly(
                "/v1/chat/completions", "/v1/chat/completions", "/v1/chat/completions", "/mcp-rest/tools/call");
        assertThat(GATEWAY_CALLS.get(0).getBody().readUtf8()).contains("\"model\":\"agent-chat\"");
        assertThat(GATEWAY_CALLS.get(1).getBody().readUtf8()).contains("\"model\":\"customer-chat\"");
        assertThat(GATEWAY_CALLS.get(3).getBody().readUtf8())
                .contains("\"server_id\":\"1f769216-90a5-42db-9a61-35fd9325ff12\"", "\"name\":\"git_list_files\"");

        // one service identity, one token cache: the management-plane identity, fetched once for all four calls
        assertThat(TOKEN_CALLS).singleElement().satisfies(token -> {
            assertThat(token.getPath()).isEqualTo("/realms/cockpit/protocol/openid-connect/token");
            assertThat(token.getBody().readUtf8()).contains("grant_type=client_credentials",
                    "client_id=openjcockpit-agent-runtime");
        });
    }

    @Test
    void theAuthenticationBeansCarryNoSecretInTheirStringForm() {
        assertThat(context.getBean(LiteLlmGatewayAuthentication.class).toString())
                .contains("keycloakAuthEnabled=true").doesNotContain("boot-client-secret");
        assertThat(context.getBean(LlmGatewayProperties.class).isKeycloakAuthEnabled()).isTrue();
        assertThat(context.getBean(nl.metafactory.agentruntime.gitworkspace.GitWorkspaceProperties.class).toString())
                .contains("gatewayKeycloakAuthEnabled=true").doesNotContain("sk-boot-virtual-key");
    }
}
