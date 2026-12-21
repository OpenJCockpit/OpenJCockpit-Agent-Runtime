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

/** AI_PROVIDER=Anthropic with both gateway switches on: Anthropic gets its own key only, Keycloak is never asked. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.config.location=file:src/main/resources/",
        "AGENT_DEFINITIONS_LOCAL_ROOT=agent-definitions",
        "AI_PROVIDER=Anthropic",
        "AI_MODEL=claude-test",
        "spring.ai.anthropic.api-key=sk-ant-test",
        "OPENAI_API_KEY=sk-openai-test",
        "LITELLM_LLM_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_MCP_KEYCLOAK_AUTH_ENABLED=true",
        "LITELLM_VIRTUAL_KEY=sk-litellm-must-not-leave",
        "AGENT_RUNTIME_CLIENT_SECRET=client-secret",
        // no registration at the agent service, which would ask Keycloak for a token
        "RUNTIME_BASE_URL="
})
@ActiveProfiles("local")
class DirectAnthropicReceivesNoGatewayCredentialsBootTest {

    static final RecordingServer ANTHROPIC = new RecordingServer("""
            {"id":"msg_1","type":"message","role":"assistant","model":"claude-test",
             "content":[{"type":"text","text":"pong"}],"stop_reason":"end_turn","stop_sequence":null,
             "usage":{"input_tokens":1,"output_tokens":1}}""");
    static final RecordingServer KEYCLOAK = new RecordingServer(RecordingServer.KEYCLOAK_TOKEN);

    @DynamicPropertySource
    static void endpoints(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.anthropic.base-url", ANTHROPIC::root);
        registry.add("AGENT_RUNTIME_TOKEN_URL", () -> KEYCLOAK.url("/token"));
    }

    @AfterAll
    static void stop() throws IOException {
        ANTHROPIC.server.shutdown();
        KEYCLOAK.server.shutdown();
    }

    @Autowired ApplicationContext context;

    @Test
    void theDirectAnthropicModelSendsOnlyItsOwnApiKey() {
        var llm = context.getBean("anthropicLlm", SpringAiLlmService.class);

        assertThat(llm.getModel().call(new Prompt("ping")).getResult().getOutput().getText()).isEqualTo("pong");

        assertThat(ANTHROPIC.requests).singleElement().satisfies(call -> {
            // the Anthropic SDK's own credential (x-api-key or Authorization, depending on the SDK mode) only
            String credential = call.getHeader("x-api-key") != null ? call.getHeader("x-api-key")
                    : call.getHeader("Authorization");
            assertThat(credential).endsWith("sk-ant-test");
            assertThat(call.getHeaders().values("Authorization")).hasSizeLessThanOrEqualTo(1);
        });
        RecordingServer.assertNoGatewayCredentials(ANTHROPIC.requests, "sk-litellm-must-not-leave");
        assertThat(KEYCLOAK.requests).isEmpty();
    }
}
