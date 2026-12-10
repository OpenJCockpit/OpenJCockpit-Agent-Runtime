package nl.metafactory.agentruntime.a2a;

import com.embabel.agent.api.common.Ai;
import com.embabel.agent.api.common.PromptRunner;
import com.embabel.agent.api.tool.Tool;
import com.embabel.common.ai.model.ModelProvider;
import nl.metafactory.agentruntime.definition.tool.RegisteredAgentTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import nl.metafactory.agentruntime.management.AgentServiceClient;
import nl.metafactory.common.agentruntime.AgentTenantBinding;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = WebEnvironment.MOCK, properties = {
        "openjcockpit.agent-definitions.enabled=true",
        "openjcockpit.agent-definitions.local-root=src/test/resources/agent-definitions",
        "openjcockpit.agent-definitions.a2a.enabled=true",
        "openjcockpit.agent-definitions.a2a.public-base-url=http://embabel-agent-runtime:8082",
        "embabel.models.llms.customer-chat=test-llm"
})
@AutoConfigureMockMvc
class A2AServerContractTest {

    @TestConfiguration
    static class Tools {
        @Bean
        RegisteredAgentTool customerRead() {
            return new RegisteredAgentTool("customer.read",
                    Tool.create("customer_read", "Read own account status", in -> Tool.Result.text("A")));
        }
    }

    @MockitoBean ModelProvider modelProvider;
    @MockitoBean AgentServiceClient agentService;
    @MockitoBean Ai ai;

    @Autowired MockMvc mockMvc;

    PromptRunner runner;

    static final String SEND = """
            {"jsonrpc":"2.0","id":"req-1","method":"message/send","params":{"message":{"role":"user",
             "parts":[{"kind":"text","text":"What is the status of my account?"}],"messageId":"m-1","contextId":"ctx-1"}}}""";

    @BeforeEach
    void seed() {
        when(agentService.tenantBinding(anyString(), anyString())).thenReturn(java.util.Optional.empty());
        when(agentService.tenantBinding("tenant-a", "customer-support")).thenReturn(java.util.Optional.of(
                new AgentTenantBinding("tenant-a", "customer-support", true, null, null, false, false,
                        java.util.Set.of("customer.read"), java.util.Set.of())));
        runner = mock(PromptRunner.class, Answers.RETURNS_SELF);
        when(ai.withLlmByRole("customer-chat")).thenReturn(runner);
        when(runner.generateText(anyString())).thenReturn("Your account is active.");
    }

    private MockHttpServletRequestBuilder rpc(String body) {
        return post("/a2a/customer-support").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void unauthenticatedCallIsRejected() throws Exception {
        mockMvc.perform(rpc(SEND)).andExpect(status().isUnauthorized());
        verify(ai, never()).withLlmByRole(anyString());
    }

    @Test
    void messageSendReturnsAnA2AMessage() throws Exception {
        mockMvc.perform(rpc(SEND).header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
                        .with(jwt().jwt(j -> j.claim("tenant_id", "tenant-a").claim("preferred_username", "alice"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                .andExpect(jsonPath("$.id").value("req-1"))
                .andExpect(jsonPath("$.result.kind").value("message"))
                .andExpect(jsonPath("$.result.role").value("agent"))
                .andExpect(jsonPath("$.result.contextId").value("ctx-1"))
                .andExpect(jsonPath("$.result.messageId").isString())
                .andExpect(jsonPath("$.result.parts[0].kind").value("text"))
                .andExpect(jsonPath("$.result.parts[0].text").value("Your account is active."))
                .andExpect(jsonPath("$.result.metadata.agentVersion").value("1.0.0"))
                .andExpect(jsonPath("$.result.metadata.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"))
                .andExpect(jsonPath("$.error").doesNotExist());
        verify(ai).withLlmByRole("customer-chat");
    }

    @Test
    void tokenWithoutTenantClaimIsNotPermitted() throws Exception {
        mockMvc.perform(rpc(SEND).with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.INVALID_REQUEST))
                .andExpect(jsonPath("$.error.data.reason").value("TENANT_FORBIDDEN"));
        verify(ai, never()).withLlmByRole(anyString());
    }

    @Test
    void otherTenantCannotUseTheAgent() throws Exception {
        mockMvc.perform(rpc(SEND).with(jwt().jwt(j -> j.claim("tenant_id", "tenant-b"))))
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.INVALID_REQUEST))
                .andExpect(jsonPath("$.error.data.reason").value("TENANT_FORBIDDEN"));
    }

    @Test
    void nonBlockingSendIsPolledToACompletedA2ATask() throws Exception {
        var tenant = jwt().jwt(j -> j.claim("tenant_id", "tenant-a").subject("engine"));
        String submitted = mockMvc.perform(rpc(SEND.replace("\"params\":{", "\"params\":{\"configuration\":{\"blocking\":false},"))
                        .with(tenant))
                .andExpect(jsonPath("$.result.kind").value("task"))
                .andExpect(jsonPath("$.result.contextId").value("ctx-1"))
                .andReturn().getResponse().getContentAsString();
        String taskId = com.jayway.jsonpath.JsonPath.read(submitted, "$.result.id");

        String body = null;
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            body = mockMvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":\"p\",\"method\":\"tasks/get\",\"params\":{\"id\":\""
                            + taskId + "\"}}").with(tenant))
                    .andExpect(jsonPath("$.error").doesNotExist())
                    .andReturn().getResponse().getContentAsString();
            if (body.contains("\"completed\"")) {
                break;
            }
            Thread.sleep(20);
        }

        var mapper = io.a2a.util.Utils.OBJECT_MAPPER; // the SDK's own mapper, as A2A Java clients parse it
        var task = mapper.treeToValue(mapper.readTree(body).get("result"), io.a2a.spec.Task.class);
        org.assertj.core.api.Assertions.assertThat(task.getStatus().state()).isEqualTo(io.a2a.spec.TaskState.COMPLETED);
        org.assertj.core.api.Assertions.assertThat(task.getId()).isEqualTo(taskId);
        org.assertj.core.api.Assertions.assertThat(task.getArtifacts()).singleElement()
                .satisfies(a -> org.assertj.core.api.Assertions.assertThat(((io.a2a.spec.TextPart) a.parts().getFirst()).getText())
                        .isEqualTo("Your account is active."));
    }

    @Test
    void aCanceledTaskIsAValidA2ATask() throws Exception {
        var started = new java.util.concurrent.CountDownLatch(1);
        when(runner.generateText(anyString())).thenAnswer(inv -> {
            started.countDown();
            Thread.sleep(30_000); // interrupted by the cancel
            return "never";
        });
        var tenant = jwt().jwt(j -> j.claim("tenant_id", "tenant-a").subject("engine"));
        String submitted = mockMvc.perform(rpc(SEND.replace("\"params\":{", "\"params\":{\"configuration\":{\"blocking\":false},"))
                        .with(tenant)).andReturn().getResponse().getContentAsString();
        String taskId = com.jayway.jsonpath.JsonPath.read(submitted, "$.result.id");
        org.assertj.core.api.Assertions.assertThat(started.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        String body = mockMvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":\"c\",\"method\":\"tasks/cancel\",\"params\":{\"id\":\""
                        + taskId + "\"}}").with(tenant))
                .andReturn().getResponse().getContentAsString();

        var mapper = io.a2a.util.Utils.OBJECT_MAPPER; // the SDK's own mapper, as A2A Java clients parse it
        var task = mapper.treeToValue(mapper.readTree(body).get("result"), io.a2a.spec.Task.class);
        org.assertj.core.api.Assertions.assertThat(task.getStatus().state()).isEqualTo(io.a2a.spec.TaskState.CANCELED);
    }

    @Test
    void unsupportedMethodsAreRejectedExplicitly() throws Exception {
        var tenant = jwt().jwt(j -> j.claim("tenant_id", "tenant-a"));
        mockMvc.perform(rpc(SEND.replace("message/send", "message/stream")).with(tenant))
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.UNSUPPORTED_OPERATION));
        mockMvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tasks/get\",\"params\":{\"id\":\"t\"}}").with(tenant))
                .andExpect(jsonPath("$.id").value(2))
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.TASK_NOT_FOUND));
        mockMvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"SendMessage\"}").with(tenant))
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.METHOD_NOT_FOUND));
    }

    @Test
    void malformedRequestsGetJsonRpcErrors() throws Exception {
        var tenant = jwt().jwt(j -> j.claim("tenant_id", "tenant-a"));
        mockMvc.perform(rpc("{not json").with(tenant)).andExpect(jsonPath("$.error.code").value(A2AProtocol.PARSE_ERROR));
        mockMvc.perform(rpc(SEND.replace("\"2.0\"", "\"1.0\"")).with(tenant))
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.INVALID_REQUEST));
        mockMvc.perform(rpc(SEND.replace("\"kind\":\"text\",\"text\":\"What is the status of my account?\"",
                        "\"kind\":\"file\",\"file\":{\"uri\":\"file:///etc/passwd\"}")).with(tenant))
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.CONTENT_TYPE_NOT_SUPPORTED));
        mockMvc.perform(rpc(SEND.replace("\"role\":\"user\"", "\"role\":\"agent\"")).with(tenant))
                .andExpect(jsonPath("$.error.code").value(A2AProtocol.INVALID_PARAMS));
        verify(ai, never()).withLlmByRole(anyString());
    }
}
