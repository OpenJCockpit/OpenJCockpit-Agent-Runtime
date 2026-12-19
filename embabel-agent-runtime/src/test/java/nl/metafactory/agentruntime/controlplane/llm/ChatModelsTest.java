package nl.metafactory.agentruntime.controlplane.llm;

import com.embabel.agent.spi.support.springai.SpringAiLlmService;
import com.embabel.common.ai.model.ModelProvider;
import io.micrometer.observation.ObservationRegistry;
import nl.metafactory.agentruntime.controlplane.FakeServer;
import nl.metafactory.agentruntime.controlplane.FakeServer.Answer;
import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.controlplane.history.RunRecorder;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec;
import nl.metafactory.agentruntime.controlplane.spec.LlmProviderSpec.Type;
import nl.metafactory.agentruntime.controlplane.spec.ModelProfileSpec;
import nl.metafactory.agentruntime.definition.runtime.RunCancellation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.function.FunctionToolCallback;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The real client of each provider, against a server that speaks the provider's own protocol. */
class ChatModelsTest {

    @TempDir Path folder;
    private Workbench bench;
    private final List<String> recorded = new ArrayList<>();
    private final RunRecorder recorder = new RunRecorder() {
        @Override
        public void modelCalled(String runId, String model, int input, int output) {
            recorded.add(model + " " + input + "+" + output);
        }

        @Override
        public void event(String runId, EventType type, String subject, String detail) {
            recorded.add(type + " " + subject);
        }
    };

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
        bench.environment.put("OPENAI_API_KEY", "key-1");
        bench.put(ResourceKind.SECRET, "key", Map.of("source", "ENV", "key", "OPENAI_API_KEY"));
    }

    private static Answer answer(FakeServer.Request request) {
        String path = request.path();
        if (path.contains("/v1/messages")) {
            return Answer.json("""
                    {"id":"m","type":"message","role":"assistant","model":"big","stop_reason":"end_turn",
                     "content":[{"type":"text","text":"hello"}],"usage":{"input_tokens":3,"output_tokens":2}}""");
        }
        if (path.contains(":generateContent")) {
            return Answer.json("""
                    {"candidates":[{"content":{"role":"model","parts":[{"text":"hello"}]},"finishReason":"STOP"}],
                     "usageMetadata":{"promptTokenCount":3,"candidatesTokenCount":2,"totalTokenCount":5}}""");
        }
        if (path.contains("/api/chat")) {
            return Answer.json("""
                    {"model":"big","created_at":"2026-01-01T00:00:00Z","message":{"role":"assistant","content":"hello"},
                     "done":true,"done_reason":"stop","prompt_eval_count":3,"eval_count":2}""");
        }
        return Answer.json("""
                {"id":"c","object":"chat.completion","created":1,"model":"big","choices":[{"index":0,
                 "finish_reason":"stop","message":{"role":"assistant","content":"hello"}}],
                 "usage":{"prompt_tokens":3,"completion_tokens":2,"total_tokens":5}}""");
    }

    private LlmProviderSpec provider(Type type, String url) {
        return new LlmProviderSpec(type, url, "key", null, Map.of("X-Team", "a"), 2, 5, 0, null);
    }

    private static ModelProfileSpec profile() {
        return new ModelProfileSpec("p", "big", null, 0.5, 0.9, 100, null, null);
    }

    private ModelRouter router() {
        return new ModelRouter(() -> null, new ChatModels(ObservationRegistry.NOOP), bench.secrets);
    }

    private RoutedChatModel model(RunLimits limits, ModelRoute... routes) {
        return new RoutedChatModel(List.of(routes), limits, recorder, "run-1");
    }

    private static RunLimits limits(int modelCalls, int toolCalls) {
        return new RunLimits(modelCalls, toolCalls, new RunCancellation());
    }

    private static Prompt prompt() {
        var tool = FunctionToolCallback.builder("look_up", (Supplier<String>) () -> "x").description("Looks up").build();
        return new Prompt(List.of(new UserMessage("hi")), ToolCallingChatOptions.builder().toolCallbacks(tool).build());
    }

    @ParameterizedTest
    @EnumSource(Type.class)
    void callsEachProviderInItsOwnProtocolWithItsOwnCredential(Type type) {
        try (var server = new FakeServer(ChatModelsTest::answer)) {
            var route = router().route("large", profile(), "p", provider(type, server.url()));

            var response = model(limits(5, 5), route).call(prompt());

            assertThat(response.getResult().getOutput().getText()).isEqualTo("hello");
            assertThat(recorded).containsExactly("p/big 3+2");
            var request = server.requests.getFirst();
            assertThat(request.header(switch (type) {
                case GEMINI -> "x-goog-api-key";
                case AZURE_OPENAI -> "api-key";
                default -> "Authorization";
            })).endsWith("key-1");
            assertThat(request.header("X-Team")).isEqualTo("a");
            assertThat(request.body()).contains("look_up");
            assertThat(request.body().contains("0.5")).isEqualTo(type != Type.ANTHROPIC);
            assertThat(route.jsonToolResults()).isEqualTo(type == Type.GEMINI);
        }
    }

    @Test
    void sharesAClientUntilItsSettingsOrCredentialChange() {
        var models = new ChatModels(ObservationRegistry.NOOP);
        var spec = provider(Type.OPENAI, "http://models");
        var first = models.model(spec, "big", "a");

        assertThat(models.model(spec, "big", "a")).isSameAs(first);
        assertThat(models.model(spec, "big", "b")).isNotSameAs(first);
        assertThat(models.model(spec, "small", "a")).isNotSameAs(first);
        for (int i = 0; i < 70; i++) {
            models.model(spec, "m" + i, "a");
        }
        assertThat(models.model(spec, "big", "a")).as("the oldest are dropped").isNotSameAs(first);
    }

    @Test
    void goesThroughTheProxyAndNeedsNoCredentialForAnOpenGateway() {
        try (var proxy = new FakeServer(ChatModelsTest::answer)) {
            var open = new LlmProviderSpec(Type.OPENAI_COMPATIBLE, "http://unreachable.invalid/v1", null, null, null, 2, 5, 0,
                    proxy.url());
            var route = router().route("large", new ModelProfileSpec("p", "big", null, null, null, null, null, null), "p", open);

            assertThat(model(limits(5, 5), route).call(new Prompt("hi")).getResult().getOutput().getText()).isEqualTo("hello");
            assertThat(proxy.requests.getFirst().header("Authorization")).isNull();
        }
        for (String url : List.of("http://proxy", "https://proxy")) {
            assertThat(new ChatModels(ObservationRegistry.NOOP).model(new LlmProviderSpec(Type.ANTHROPIC, null, "key", null,
                    null, null, null, null, url), "big", "a")).isNotNull();
        }
        assertThat(new ChatModels(ObservationRegistry.NOOP).model(new LlmProviderSpec(Type.AZURE_OPENAI, "http://azure", "key",
                "2024-10-21", null, null, null, null, null), "big", "a")).isNotNull();
    }

    @Test
    void anthropicGetsNoSamplingSettingsButALimitOnTheAnswer() {
        var spec = provider(Type.ANTHROPIC, null);
        assertThat(ChatModels.options(spec, profile()).getMaxTokens()).isEqualTo(100);
        var options = ChatModels.options(spec, new ModelProfileSpec("p", "big", null, 0.5, 0.9, null, null, null));
        assertThat(options.getTemperature()).isNull();
        assertThat(options.getTopP()).isNull();
        assertThat(options.getMaxTokens()).isEqualTo(8192);
    }

    @Test
    void fallsBackToTheNextModelWithinOneModelCall() {
        try (var broken = new FakeServer(request -> Answer.status(500)); var server = new FakeServer(ChatModelsTest::answer)) {
            var first = router().route("a", profile(), "first", provider(Type.OPENAI_COMPATIBLE, broken.url()));
            var second = router().route("b", profile(), "second", provider(Type.ANTHROPIC, server.url()));

            assertThat(model(limits(1, 1), first, second).call(prompt()).getResult().getOutput().getText()).isEqualTo("hello");
            assertThat(recorded).containsExactly("MODEL_FAILED first/big", "second/big 3+2");
            assertThatThrownBy(() -> model(limits(1, 1), first).call(prompt())).isInstanceOf(RuntimeException.class);
        }
    }

    @Test
    void endsARunAtItsLimits() {
        var chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("x")))));
        var route = new ModelRoute("p", "p", "m", chat, () -> ChatOptions.builder().build(), List.of(), false);
        var limits = limits(1, 1);
        var model = model(limits, route);

        model.call(prompt());
        assertThatThrownBy(() -> model.call(prompt())).hasMessage("more than 1 model calls");
        var tools = limits(5, 1);
        assertThat(tools.takeToolCall()).isTrue();
        assertThat(tools.takeToolCall()).isFalse();
        assertThatThrownBy(() -> model(tools, route).call(prompt())).hasMessage("more than 1 tool calls");
        var cancelled = new RunCancellation();
        cancelled.cancel();
        assertThatThrownBy(() -> model(new RunLimits(1, 1, cancelled), route).call(prompt()))
                .isInstanceOf(RunCancellation.RunCancelledException.class);
    }

    @Test
    void aRoleUsesTheModelOfTheRuntimeItself() {
        var chat = mock(ChatModel.class);
        when(chat.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("own")))));
        var models = mock(ModelProvider.class);
        when(models.getLlm(any())).thenAnswer(call -> new SpringAiLlmService("gpt", "LiteLLM", chat));
        var router = new ModelRouter(() -> models, new ChatModels(ObservationRegistry.NOOP), bench.secrets);

        var route = router.route("own", new ModelProfileSpec(null, null, "agent-chat", 0.1, null, 50, null, null), null, null);

        assertThat(route.label()).isEqualTo("LiteLLM/gpt");
        assertThat(route.options().get().getTemperature()).isEqualTo(0.1);
        assertThat(model(limits(1, 1), route).call(prompt()).getResult().getOutput().getText()).isEqualTo("own");
        var options = ModelRouter.llmFor(List.of(route), limits(1, 1), recorder, "run-1", Duration.ofSeconds(9));
        assertThat(options.getTimeout()).isEqualTo(Duration.ofSeconds(9));
        var gemini = new ModelRoute("g", "g", "g", chat, () -> null, List.of(), true);
        assertThat(ModelRouter.llmFor(List.of(route, gemini), limits(1, 1), recorder, "run-1", Duration.ofSeconds(9)))
                .isNotNull();
        assertThat(model(limits(1, 1), route).getOptions()).isInstanceOf(ToolCallingChatOptions.class);
    }
}
