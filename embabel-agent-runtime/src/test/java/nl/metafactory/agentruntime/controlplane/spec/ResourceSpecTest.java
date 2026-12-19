package nl.metafactory.agentruntime.controlplane.spec;

import nl.metafactory.agentruntime.controlplane.resource.ResourceCodec;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec.Reference;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.AGENT_BINDING;
import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.LLM_PROVIDER;
import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.MODEL_PROFILE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourceSpecTest {

    private static ResourceSpec read(ResourceKind kind, String json) {
        return new ResourceCodec().typed(kind, JsonMapper.builder().build().readTree(json));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "SECRET|{}|source is required",
            "SECRET|{'source':'ENV'}|key is required",
            "SECRET|{'source':'FILE','key':'../passwd'}|key is not a valid name",
            "LLM_PROVIDER|{}|type is required",
            "LLM_PROVIDER|{'type':'OPENAI'}|credentialRef is required",
            "LLM_PROVIDER|{'type':'OPENAI_COMPATIBLE'}|baseUrl is required",
            "LLM_PROVIDER|{'type':'OPENAI_COMPATIBLE','baseUrl':'file:///etc'}|baseUrl must be an http or https address",
            "LLM_PROVIDER|{'type':'OPENAI_COMPATIBLE','baseUrl':'http://a b'}|baseUrl is not a valid address",
            "LLM_PROVIDER|{'type':'OPENAI_COMPATIBLE','baseUrl':'http://me:pw@host'}|baseUrl must not contain a user name",
            "LLM_PROVIDER|{'type':'OLLAMA','credentialRef':'Not A Slug'}|credentialRef is not a valid name",
            "LLM_PROVIDER|{'type':'OLLAMA','headers':{'Authorization':'x'}}|looks like a credential",
            "LLM_PROVIDER|{'type':'OLLAMA','headers':{'a b':'x'}}|not a valid header name",
            "LLM_PROVIDER|{'type':'OLLAMA','maxRetries':11}|maxRetries must be 0 to 10",
            "LLM_PROVIDER|{'type':'OLLAMA','requestTimeoutSeconds':0}|requestTimeoutSeconds must be greater than 0",
            "LLM_PROVIDER|{'type':'OLLAMA','proxyUrl':'http://proxy:3128'}|proxyUrl is not supported for OLLAMA",
            "LLM_PROVIDER|{'type':'OLLAMA','surprise':1}|spec is not valid",
            "MODEL_PROFILE|{}|choose either a provider or a role",
            "MODEL_PROFILE|{'providerRef':'p','model':'m','role':'r'}|choose either a provider or a role",
            "MODEL_PROFILE|{'providerRef':'p'}|model is required",
            "MODEL_PROFILE|{'role':'r','model':'m'}|a role already decides the model",
            "MODEL_PROFILE|{'role':'r','temperature':3}|temperature must be 0 to 2",
            "MODEL_PROFILE|{'role':'r','topP':0}|topP must be above 0",
            "MCP_SERVER|{'url':'http://mcp'}|transport is required",
            "MCP_SERVER|{'transport':'SSE','url':'http://mcp','credentialHeader':'a:b'}|credentialHeader",
            "GUARDRAIL|{'type':'PII'}|choose at least one stage",
            "GUARDRAIL|{'type':'DENY_PATTERNS','stages':['INPUT']}|patterns is required",
            "GUARDRAIL|{'type':'DENY_PATTERNS','stages':['INPUT'],'patterns':['[']}|is not a valid expression",
            "GUARDRAIL|{'type':'MAX_LENGTH','stages':['INPUT']}|maxLength is required",
            "GUARDRAIL|{'type':'JSON_OUTPUT','stages':['INPUT']}|OUTPUT stage only",
            "POLICY|{}|add at least one rule",
            "POLICY|{'rules':[{'tools':['a']}]}|effect is required",
            "POLICY|{'rules':[{'effect':'ALLOW'}]}|needs at least one tool",
            "POLICY|{'rules':[{'effect':'ALLOW','tools':['A B']}]}|invalid tool name",
            "AGENT_BINDING|{}|agentRef is required",
            "AGENT_BINDING|{'agentRef':'a'}|modelProfileRef is required",
            "AGENT_BINDING|{'agentRef':'a','modelProfileRef':'m','skills':['s','s']}|skills contains a duplicate",
            "AGENT_BINDING|{'agentRef':'a','modelProfileRef':'m','mcpServers':[{'serverRef':'s'}]}|at least one tool of MCP server s",
            "AGENT_BINDING|{'agentRef':'a','modelProfileRef':'m','execution':{'maxIterations':21}}|maxIterations can be at most 20",
            "AGENT_BINDING|{'agentRef':'a','modelProfileRef':'m','execution':{'timeoutSeconds':3001}}|timeoutSeconds can be at most 3000",
            "A2A_AGENT|{}|cardUrl is required"})
    void refusesSettingsThatCannotWork(ResourceKind kind, String json, String message) {
        assertThatThrownBy(() -> read(kind, json.replace('\'', '"')))
                .isInstanceOf(InvalidDefinitionException.class).hasMessageContaining(message);
    }

    @Test
    void namesEverythingItNeeds() {
        assertThat(read(AGENT_BINDING, """
                {"agentRef":"a","modelProfileRef":"m","mcpServers":[{"serverRef":"s","allowedTools":["t"]}],
                 "guardrails":["g"],"policies":["p"]}""").references()).containsExactly(
                new Reference(MODEL_PROFILE, "m"), new Reference(ResourceKind.MCP_SERVER, "s"),
                new Reference(ResourceKind.GUARDRAIL, "g"), new Reference(ResourceKind.POLICY, "p"));
        assertThat(read(MODEL_PROFILE, "{\"providerRef\":\"p\",\"model\":\"m\",\"fallbacks\":[\"other\"]}").references())
                .containsExactly(new Reference(LLM_PROVIDER, "p"), new Reference(MODEL_PROFILE, "other"));
        assertThat(read(MODEL_PROFILE, "{\"role\":\"agent-chat\"}").references()).isEmpty();
        for (var kind : java.util.Map.of(LLM_PROVIDER, "{\"type\":\"GEMINI\",\"credentialRef\":\"key\"}",
                ResourceKind.MCP_SERVER, "{\"transport\":\"SSE\",\"url\":\"http://m\",\"credentialRef\":\"key\"}",
                ResourceKind.A2A_AGENT, "{\"cardUrl\":\"http://a\",\"credentialRef\":\"key\"}").entrySet()) {
            assertThat(read(kind.getKey(), kind.getValue()).references())
                    .containsExactly(new Reference(ResourceKind.SECRET, "key"));
        }
        assertThat(read(ResourceKind.SECRET, "{\"source\":\"STORED\"}").references()).isEmpty();
    }

    @Test
    void fillsInDefaults() {
        var provider = (LlmProviderSpec) read(LLM_PROVIDER, "{\"type\":\"OLLAMA\",\"baseUrl\":\"http://ollama:11434//\"}");
        assertThat(provider.endpoint()).isEqualTo("http://ollama:11434");
        assertThat(provider.connectTimeout()).isEqualTo(45);
        assertThat(provider.requestTimeout()).isEqualTo(600);
        assertThat(provider.retries()).isZero();
        var own = (LlmProviderSpec) read(LLM_PROVIDER, """
                {"type":"OPENAI","credentialRef":"key","proxyUrl":"http://proxy:3128","headers":{"X-Team":"a","X-Env":"b"},"connectTimeoutSeconds":1,"requestTimeoutSeconds":2,"maxRetries":3}""");
        assertThat(own.endpoint()).isEqualTo("https://api.openai.com/v1");
        assertThat(own.connectTimeout()).isEqualTo(1);
        assertThat(own.requestTimeout()).isEqualTo(2);
        assertThat(own.retries()).isEqualTo(3);
        var execution = ((AgentBindingSpec) read(AGENT_BINDING, "{\"agentRef\":\"a\",\"modelProfileRef\":\"m\"}")).execution();
        assertThat(execution.timeout()).isEqualTo(600);
        assertThat(execution.toolCalls()).isEqualTo(50);
        assertThat(execution.iterations()).isEqualTo(20);
    }
}
