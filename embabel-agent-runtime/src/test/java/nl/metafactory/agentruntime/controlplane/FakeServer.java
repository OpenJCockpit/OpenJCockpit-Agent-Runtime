package nl.metafactory.agentruntime.controlplane;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/** A real HTTP server in the role of an LLM provider, an MCP server or another agent. */
public final class FakeServer implements AutoCloseable {

    public static final JsonMapper JSON = JsonMapper.builder().build();

    public record Request(String method, String path, Map<String, List<String>> headers, String body) {

        public String header(String name) {
            return headers.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase(name))
                    .map(entry -> entry.getValue().getFirst()).findFirst().orElse(null);
        }

        public JsonNode json() {
            return JSON.readTree(body);
        }
    }

    public record Answer(int status, Map<String, String> headers, String body) {

        public static Answer json(Object body) {
            return new Answer(200, Map.of("Content-Type", "application/json"),
                    body instanceof String text ? text : JSON.writeValueAsString(body));
        }

        public static Answer status(int status) {
            return new Answer(status, Map.of(), "");
        }
    }

    public final List<Request> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    public FakeServer(Function<Request, Answer> answers) {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try (exchange) {
                var request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        Map.copyOf(exchange.getRequestHeaders()),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                requests.add(request);
                var answer = answers.apply(request);
                answer.headers().forEach(exchange.getResponseHeaders()::set);
                byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
                if (body.length > 0) {
                    exchange.getResponseBody().write(body);
                }
            }
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    /** Answers like OpenAI: calls {@code tool} when it is not null and has not been called yet, else says the text. */
    public static FakeServer openAi(String text, String tool, String arguments) {
        return new FakeServer(request -> {
            if (request.path().endsWith("/models")) {
                return Answer.json(Map.of("data", List.of(Map.of("id", "small"), Map.of("id", "large"))));
            }
            boolean called = request.body().contains("\"role\":\"tool\"");
            var message = tool == null || called ? Map.of("role", "assistant", "content", text)
                    : Map.of("role", "assistant", "tool_calls", List.of(Map.of("id", "call-1", "type", "function",
                    "function", Map.of("name", tool, "arguments", arguments))));
            return Answer.json(Map.of("id", "c-1", "object", "chat.completion", "created", 1, "model", "large",
                    "choices", List.of(Map.of("index", 0, "message", message,
                            "finish_reason", tool == null || called ? "stop" : "tool_calls")),
                    "usage", Map.of("prompt_tokens", 11, "completion_tokens", 7, "total_tokens", 18)));
        });
    }

    /** An MCP server (streamable HTTP) whose tools answer with the result of {@code call}. */
    public static FakeServer mcp(List<String> tools, Function<JsonNode, Map<String, Object>> call) {
        return new FakeServer(request -> {
            if (!request.method().equals("POST")) {
                return Answer.status(405);
            }
            var message = request.json();
            if (!message.has("id")) {
                return Answer.status(202);
            }
            Object result = switch (message.path("method").asString()) {
                case "initialize" -> Map.of("protocolVersion", message.path("params").path("protocolVersion").asString(),
                        "capabilities", Map.of("tools", Map.of()), "serverInfo", Map.of("name", "fake", "version", "1"));
                case "tools/list" -> Map.of("tools", tools.stream().map(name -> Map.of("name", name,
                        "description", "Does " + name, "inputSchema", Map.of("type", "object"))).toList());
                default -> call.apply(message.path("params"));
            };
            return Answer.json(Map.of("jsonrpc", "2.0", "id", message.get("id"), "result", result));
        });
    }

    public static Map<String, Object> text(String text) {
        return Map.of("content", List.of(Map.of("type", "text", "text", text)), "isError", false);
    }
}
