package nl.metafactory.agentruntime.controlplane.mcp;

import com.embabel.agent.api.tool.Tool;
import io.modelcontextprotocol.spec.McpSchema;
import nl.metafactory.agentruntime.controlplane.FakeServer;
import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.spec.McpServerSpec;
import nl.metafactory.agentruntime.controlplane.spec.McpServerSpec.Transport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static nl.metafactory.agentruntime.controlplane.FakeServer.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpConnectionsTest {

    @TempDir Path folder;
    private Workbench bench;

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
        bench.environment.put("OPENAI_API_KEY", "key-1");
        bench.put(ResourceKind.SECRET, "key", Map.of("source", "ENV", "key", "OPENAI_API_KEY"));
    }

    @AfterEach
    void close() {
        bench.mcp.close();
    }

    private static McpServerSpec spec(FakeServer server, String header) {
        return new McpServerSpec(Transport.STREAMABLE_HTTP, server.url() + "/mcp?v=1", "key", header, Map.of("X-Team", "a"), 5);
    }

    private Tool bound(String name, McpServerSpec spec) {
        var tool = bench.mcp.tools("files", spec, false).stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
        return bench.mcp.bind("files", spec, tool).tool();
    }

    @Test
    void listsAndCallsTheToolsOfAServer() {
        try (var server = FakeServer.mcp(List.of("Read-File"), params -> text("content of " + params.path("arguments").path("path").asString("")))) {
            var spec = spec(server, null);
            var tool = bound("Read-File", spec);

            assertThat(tool.getDefinition().getName()).isEqualTo("mcp_files_read_file");
            assertThat(tool.getDefinition().getDescription()).isEqualTo("Does Read-File");
            assertThat(tool.getDefinition().getInputSchema().toJsonSchema()).contains("object");
            assertThat(tool.getDefinition().getInputSchema().getParameters()).isEmpty();
            assertThat(tool.call("{\"path\":\"a.txt\"}")).isEqualTo(Tool.Result.text("content of a.txt"));
            assertThat(tool.call("")).isEqualTo(Tool.Result.text("content of "));
            assertThat(((Tool.Result.Error) tool.call("[1")).getMessage()).contains("not a JSON object");
            var request = server.requests.getFirst();
            assertThat(request.path()).isEqualTo("/mcp?v=1");
            assertThat(request.header("Authorization")).isEqualTo("Bearer key-1");
            assertThat(request.header("X-Team")).isEqualTo("a");
        }
    }

    @Test
    void readsTheListAgainAfterAMinuteAndReconnectsWithANewCredential() {
        try (var server = FakeServer.mcp(List.of("read"), params -> text("x"))) {
            var spec = spec(server, "X-Key");
            java.util.function.LongSupplier lists = () -> server.requests.stream().filter(r -> r.body().contains("tools/list")).count();
            bench.mcp.tools("files", spec, false);
            bench.mcp.tools("files", spec, false);
            assertThat(lists.getAsLong()).isEqualTo(1);
            bench.mcp.tools("files", spec, true);
            assertThat(lists.getAsLong()).isEqualTo(2);
            bench.clock.now = bench.clock.now.plusSeconds(61);
            bench.mcp.tools("files", spec, false);
            assertThat(lists.getAsLong()).isEqualTo(3);

            bench.environment.put("OPENAI_API_KEY", "key-2");
            bench.mcp.tools("files", spec, false);
            assertThat(server.requests.getFirst().header("X-Key")).isEqualTo("key-1");
            assertThat(server.requests.stream().filter(r -> r.body().contains("tools/list")).toList().getLast().header("X-Key"))
                    .isEqualTo("key-2");
        }
    }

    @Test
    void aFailedCallIsToldToTheModelAndNotRepeated() {
        var server = FakeServer.mcp(List.of("read"), params -> Map.of("isError", true, "content",
                List.of(Map.of("type", "text", "text", "no such file"), Map.of("type", "image", "data", "eA==", "mimeType", "image/png"))));
        var spec = spec(server, null);
        var tool = bound("read", spec);
        assertThat(((Tool.Result.Error) tool.call("{}")).getMessage()).isEqualTo("no such file\n[image]");
        server.close();

        assertThat(((Tool.Result.Error) tool.call("{}")).getMessage()).isEqualTo("the tool server could not be reached");
        assertThatThrownBy(() -> bench.mcp.tools("files", spec, true)).hasMessage("MCP server files could not be reached");
        bench.environment.clear();
        assertThatThrownBy(() -> bench.mcp.tools("files", spec, true)).hasMessage("secret key has no value");
    }

    @Test
    void cutsAnEndlessResult() {
        try (var server = FakeServer.mcp(List.of("read"), params -> text("x".repeat(200_001)))) {
            assertThat(((Tool.Result.Text) bound("read", spec(server, null)).call("{}")).getContent()).endsWith("\n[truncated]");
        }
    }

    @Test
    void aServerThatDoesNotSpeakSseIsUnavailable() {
        try (var server = new FakeServer(request -> FakeServer.Answer.status(404))) {
            assertThatThrownBy(() -> bench.mcp.tools("files",
                    new McpServerSpec(Transport.SSE, server.url(), null, null, null, 2), false))
                    .isInstanceOf(McpConnections.McpUnavailableException.class);
            assertThat(server.requests.getFirst().path()).isEqualTo("/");
        }
    }

    @Test
    void aToolNameMustFitWhatModelsAccept() {
        assertThat(McpConnections.bindable("files", "read")).isTrue();
        assertThat(McpConnections.bindable("files", "x".repeat(80))).isFalse();
        assertThat(McpConnections.bindable("files", "%%")).isFalse();
        var nameless = McpSchema.Tool.builder("read", Map.of("type", "object")).build();
        assertThat(bench.mcp.bind("files", new McpServerSpec(Transport.SSE, "http://m", null, null, null, null), nameless)
                .tool().getDefinition().getDescription()).isEqualTo("read");
    }
}
