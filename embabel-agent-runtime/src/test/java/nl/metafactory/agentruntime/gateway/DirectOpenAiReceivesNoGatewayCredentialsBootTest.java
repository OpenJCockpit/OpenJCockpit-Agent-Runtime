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

/** AI_PROVIDER=OpenAI with both gateway switches on: OpenAI gets its own key only, Keycloak is never asked. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.config.location=file:src/main/resources/",
        "AGENT_DEFINITIONS_LOCAL_ROOT=agent-definitions",
        "AI_PROVIDER=OpenAI",
        "AI_MODEL=gpt-4o",
        "OPENAI_API_KEY=sk-openai-test",
        "LITELLM_LLM_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_MCP_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_VIRTUAL_KEY=sk-litellm-must-not-leave",
        "AGENT_RUNTIME_CLIENT_SECRET=client-secret",
        // no registration at the agent service, which would ask Keycloak for a token
        "RUNTIME_BASE_URL="
})
@ActiveProfiles("local")
class DirectOpenAiReceivesNoGatewayCredentialsBootTest {

    static final RecordingServer OPENAI = new RecordingServer("""
            {"id":"c","object":"chat.completion","created":1,"model":"gpt-4o",
             "choices":[{"index":0,"message":{"role":"assistant","content":"pong"},"finish_reason":"stop"}],
             "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}""");
    static final RecordingServer KEYCLOAK = new RecordingServer(RecordingServer.KEYCLOAK_TOKEN);

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.openai.base-url", OPENAI::root);
        registry.add("AGENT_RUNTIME_TOKEN_URL", () -> KEYCLOAK.url("/token"));
    }

    @AfterAll
    static void stop() throws IOException {
        OPENAI.server.shutdown();
        KEYCLOAK.server.shutdown();
    }

    @Autowired ApplicationContext context;

    @Test
    void theDirectOpenAiModelSendsOnlyItsOwnApiKey() {
        var llm = context.getBean("openAiLlm", SpringAiLlmService.class);

        assertThat(llm.getModel().call(new Prompt("ping")).getResult().getOutput().getText()).isEqualTo("pong");

        assertThat(OPENAI.requests).singleElement().satisfies(call ->
                assertThat(call.getHeaders().values("Authorization")).containsExactly("Bearer sk-openai-test"));
        RecordingServer.assertNoGatewayCredentials(OPENAI.requests, "sk-litellm-must-not-leave");
        assertThat(KEYCLOAK.requests).isEmpty();
    }
}
