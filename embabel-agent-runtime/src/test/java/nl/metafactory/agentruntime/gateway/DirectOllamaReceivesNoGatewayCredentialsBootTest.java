package nl.metafactory.agentruntime.gateway;

import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The direct Ollama coding route (LLM_CODING_ROUTE=direct) with both gateway switches on: Ollama gets no credential
 * at all. Only the gateway model aliases, which do go through LiteLLM, are authenticated.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.config.location=file:src/main/resources/",
        "AGENT_DEFINITIONS_LOCAL_ROOT=agent-definitions",
        "LLM_CODING_ROUTE=direct",
        "OLLAMA_MODEL=qwen-test",
        "OPENAI_API_KEY=sk-openai-test",
        "LITELLM_LLM_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_MCP_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_VIRTUAL_KEY=sk-litellm-must-not-leave",
        "AGENT_RUNTIME_CLIENT_SECRET=client-secret",
        // no registration at the agent service, which would ask Keycloak for a token
        "RUNTIME_BASE_URL="
})
@ActiveProfiles("local")
class DirectOllamaReceivesNoGatewayCredentialsBootTest {

    static final RecordingServer OLLAMA = new RecordingServer("""
            {"model":"qwen-test","created_at":"2026-01-01T00:00:00Z",
             "message":{"role":"assistant","content":"pong"},"done":true,"done_reason":"stop"}""");
    static final RecordingServer KEYCLOAK = new RecordingServer(RecordingServer.KEYCLOAK_TOKEN);

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        registry.add("OLLAMA_BASE_URL", OLLAMA::root);
        registry.add("AGENT_RUNTIME_TOKEN_URL", () -> KEYCLOAK.url("/token"));
    }

    @AfterAll
    static void stop() throws IOException {
        OLLAMA.server.shutdown();
        KEYCLOAK.server.shutdown();
    }

    @Autowired ApplicationContext context;

    @Test
    void theDirectOllamaModelSendsNoCredential() {
        var llm = context.getBean("ollamaCodingLlm", SpringAiLlmService.class);

        assertThat(llm.getModel().call(new Prompt("ping")).getResult().getOutput().getText()).isEqualTo("pong");

        assertThat(OLLAMA.requests).singleElement().satisfies(call -> {
            assertThat(call.getPath()).isEqualTo("/api/chat");
            assertThat(call.getHeader("Authorization")).isNull();
        });
        RecordingServer.assertNoGatewayCredentials(OLLAMA.requests, "sk-litellm-must-not-leave");
        assertThat(KEYCLOAK.requests).isEmpty();
    }
}
