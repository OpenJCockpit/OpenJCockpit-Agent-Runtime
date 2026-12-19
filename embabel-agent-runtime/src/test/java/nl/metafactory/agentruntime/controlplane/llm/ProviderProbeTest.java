package nl.metafactory.agentruntime.controlplane.llm;

import nl.metafactory.agentruntime.controlplane.FakeServer;
import nl.metafactory.agentruntime.controlplane.FakeServer.Answer;
import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderProbeTest {

    @TempDir Path folder;
    private Workbench bench;
    private ProviderProbe probe;

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
        bench.environment.put("OPENAI_API_KEY", "key-1");
        bench.put(ResourceKind.SECRET, "key", Map.of("source", "ENV", "key", "OPENAI_API_KEY"));
        probe = new ProviderProbe(bench.secrets, bench.clock);
    }

    private ProviderProbe.Result check(String type, String url) {
        return probe.check(bench.put(ResourceKind.LLM_PROVIDER, "p",
                Map.of("type", type, "baseUrl", url, "credentialRef", "key")));
    }

    @ParameterizedTest
    @CsvSource({"OPENAI,/models,Authorization,id", "OPENAI_COMPATIBLE,/models,Authorization,id",
            "ANTHROPIC,/v1/models?limit=1000,Authorization,id", "GEMINI,/v1beta/models?pageSize=1000,x-goog-api-key,name",
            "OLLAMA,/api/tags,Authorization,name", "AZURE_OPENAI,/openai/models?api-version=2024-10-21,api-key,id"})
    void listsTheModelsOfEachProvider(String type, String path, String header, String field) {
        String list = field.equals("id") ? "{\"data\":[{\"id\":\"b\"},{\"id\":\"a\"},{}]}"
                : "{\"models\":[{\"name\":\"models/b\"},{\"name\":\"a\"}]}";
        try (var server = new FakeServer(request -> Answer.json(list))) {
            var result = check(type, server.url());

            assertThat(result.ok()).isTrue();
            assertThat(result.models()).containsExactly("a", "b");
            assertThat(server.requests.getFirst().path()).isEqualTo(path);
            assertThat(server.requests.getFirst().header(header)).endsWith("key-1");
            assertThat(probe.latest()).containsEntry("p", result);
        }
    }

    @Test
    void saysWhyAProviderDoesNotWorkWithoutRepeatingItsAnswer() {
        try (var server = new FakeServer(request -> new Answer(401, Map.of(), "your key key-1 is wrong"))) {
            assertThat(check("OPENAI", server.url()).error()).isEqualTo("the provider answered HTTP 401");
        }
        assertThat(check("OPENAI", "http://127.0.0.1:1").error()).isEqualTo("the provider could not be reached");
        bench.environment.clear();
        assertThat(check("OPENAI", "http://127.0.0.1:1").error()).isEqualTo("secret key has no value");
    }

    @Test
    void neverTakesTheCredentialToAnotherHost() {
        try (var other = new FakeServer(request -> Answer.json("{}"));
             var server = new FakeServer(request -> new Answer(302, Map.of("Location", other.url()), ""))) {
            check("OPENAI", server.url());
            assertThat(other.requests).isEmpty();
        }
    }
}
