package nl.metafactory.agentruntime.controlplane.mcp;

import com.embabel.agent.api.tool.Tool;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.spec.McpServerSpec;
import nl.metafactory.agentruntime.definition.tool.RegisteredAgentTool;
import nl.metafactory.common.agentdefinition.Identifiers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Connections to MCP servers, shared by all runs and renewed when the settings or the credential change. */
public class McpConnections implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(McpConnections.class);
    private static final Duration TOOLS_TTL = Duration.ofSeconds(60);
    private static final int MAX_RESULT_CHARS = 200_000;

    /** The server could not be reached or refused the connection. */
    public static final class McpUnavailableException extends RuntimeException {
        McpUnavailableException(String message) {
            super(message);
        }
    }

    private static final class Connection {
        private final McpServerSpec server;
        private final String credential;
        private final McpSyncClient client;
        private List<McpSchema.Tool> tools;
        private Instant toolsUntil = Instant.MIN;

        private Connection(McpServerSpec server, String credential, McpSyncClient client) {
            this.server = server;
            this.credential = credential;
            this.client = client;
        }
    }

    private final SecretResolver secrets;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    /** One per server, so a server that does not answer only holds up its own callers. */
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public McpConnections(SecretResolver secrets, Clock clock) {
        this.secrets = secrets;
        this.clock = clock;
    }

    /** The tools the server offers; at most a minute old unless {@code fresh}. */
    public List<McpSchema.Tool> tools(String id, McpServerSpec server, boolean fresh) {
        synchronized (lock(id)) {
            return readTools(id, server, fresh);
        }
    }

    private Object lock(String id) {
        return locks.computeIfAbsent(id, key -> new Object());
    }

    private List<McpSchema.Tool> readTools(String id, McpServerSpec server, boolean fresh) {
        try {
            var connection = connection(id, server);
            if (fresh || !clock.instant().isBefore(connection.toolsUntil)) {
                connection.tools = connection.client.listTools().tools();
                connection.toolsUntil = clock.instant().plus(TOOLS_TTL);
            }
            return connection.tools;
        } catch (SecretResolver.SecretUnavailableException e) {
            throw new McpUnavailableException(e.getMessage());
        } catch (RuntimeException e) {
            drop(id);
            log.warn("mcp.server.unavailable server={} error={}", id, e.getClass().getSimpleName());
            throw new McpUnavailableException("MCP server " + id + " could not be reached");
        }
    }

    /** The id policies and the execution history use for a tool of a server. */
    public static String toolId(String serverId, String toolName) {
        return "mcp." + serverId + "."
                + toolName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    /** False when the name does not fit the 64 characters models accept for a function. */
    public static boolean bindable(String serverId, String toolName) {
        String id = toolId(serverId, toolName);
        return id.length() <= Identifiers.MAX_LENGTH && Identifiers.QUALIFIED.matcher(id).matches();
    }

    public RegisteredAgentTool bind(String serverId, McpServerSpec server, McpSchema.Tool tool) {
        String id = toolId(serverId, tool.name());
        String schema = json.writeValueAsString(tool.inputSchema());
        String description = tool.description() == null ? tool.name() : tool.description();
        return new RegisteredAgentTool(id, Tool.create(RegisteredAgentTool.llmName(id), description, new Schema(schema),
                input -> call(serverId, server, tool.name(), input)));
    }

    private Tool.Result call(String serverId, McpServerSpec server, String tool, String input) {
        McpSyncClient client;
        Map<String, Object> arguments;
        try {
            arguments = input.isBlank() ? Map.of() : json.readValue(input, Map.class);
        } catch (tools.jackson.core.JacksonException e) {
            return Tool.Result.error("the arguments are not a JSON object");
        }
        try {
            synchronized (lock(serverId)) {
                client = connection(serverId, server).client;
            }
            var result = client.callTool(new McpSchema.CallToolRequest(tool, arguments));
            String text = result.content().stream()
                    .map(content -> content instanceof McpSchema.TextContent t ? t.text() : "[" + content.type() + "]")
                    .collect(Collectors.joining("\n"));
            text = text.length() > MAX_RESULT_CHARS ? text.substring(0, MAX_RESULT_CHARS) + "\n[truncated]" : text;
            return Boolean.TRUE.equals(result.isError()) ? Tool.Result.error(text) : Tool.Result.text(text);
        } catch (RuntimeException e) {
            // not repeated: the server may have carried it out
            log.warn("mcp.tool.failed server={} tool={} error={}", serverId, tool, e.getClass().getSimpleName());
            synchronized (lock(serverId)) {
                drop(serverId);
            }
            return Tool.Result.error("the tool server could not be reached");
        }
    }

    private Connection connection(String id, McpServerSpec server) {
        String credential = secrets.resolve(server.credentialRef());
        var current = connections.get(id);
        if (current != null && current.server.equals(server) && Objects.equals(current.credential, credential)) {
            return current;
        }
        drop(id);
        var client = McpClient.sync(transport(server, credential)).requestTimeout(Duration.ofSeconds(server.timeout()))
                .initializationTimeout(Duration.ofSeconds(server.timeout()))
                .clientInfo(new McpSchema.Implementation("openjcockpit-agent-runtime", "1")).build();
        var created = new Connection(server, credential, client);
        connections.put(id, created);
        client.initialize();
        return created;
    }

    private static McpClientTransport transport(McpServerSpec server, String credential) {
        URI uri = URI.create(server.url());
        String base = uri.getScheme() + "://" + uri.getRawAuthority();
        String path = (uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        McpSyncHttpClientRequestCustomizer headers = (request, method, endpoint, body, context) -> {
            server.headers().forEach(request::setHeader);
            if (credential != null) {
                boolean bearer = server.credentialHeader() == null;
                request.setHeader(bearer ? "Authorization" : server.credentialHeader(),
                        bearer ? "Bearer " + credential : credential);
            }
        };
        var connect = Duration.ofSeconds(server.timeout());
        return switch (server.transport()) {
            case STREAMABLE_HTTP -> HttpClientStreamableHttpTransport.builder(base).endpoint(path).connectTimeout(connect)
                    .customizeClient(http -> http.followRedirects(HttpClient.Redirect.NEVER))
                    .httpRequestCustomizer(headers).build();
            case SSE -> HttpClientSseClientTransport.builder(base).sseEndpoint(path).connectTimeout(connect)
                    .customizeClient(http -> http.followRedirects(HttpClient.Redirect.NEVER))
                    .httpRequestCustomizer(headers).build();
        };
    }

    private void drop(String id) {
        var connection = connections.remove(id);
        if (connection != null) {
            connection.client.close();
        }
    }

    @Override
    public void close() {
        List.copyOf(connections.keySet()).forEach(this::drop);
    }

    private record Schema(String toJsonSchema) implements Tool.InputSchema {
        @Override
        public List<Tool.Parameter> getParameters() {
            return List.of();
        }
    }
}
