package nl.metafactory.agentruntime.a2a;

import com.embabel.agent.api.validation.guardrails.GuardRailViolationException;
import com.embabel.common.core.validation.ValidationSeverity;
import nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.model.ResolutionFailure;
import nl.metafactory.agentruntime.definition.resolver.PublishedAgentLookup;
import nl.metafactory.agentruntime.definition.runtime.AgentRunService;
import nl.metafactory.agentruntime.definition.runtime.ConfiguredDefinitionAgent;
import nl.metafactory.agentruntime.gitworkspace.GitWorkspaceProperties;
import nl.metafactory.agentruntime.workflowrun.WorkflowRunScopeResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class A2AInboundAdapterTest {

    private AgentRunService runs;
    private ManualExecutor executor;
    private TaskStoreDatabase db;
    private A2ATaskStore store;
    private A2AInboundAdapter adapter;

    @BeforeEach
    void setUp() {
        runs = mock(AgentRunService.class);
        executor = new ManualExecutor();
        db = new TaskStoreDatabase();
        store = db.store(TaskStoreDatabase.config(4), executor, java.time.Clock.systemUTC());
        adapter = new A2AInboundAdapter(runs, new AgentDefinitionProperties(), mock(WorkflowRunScopeResolver.class),
                new GitWorkspaceProperties(), store, PublishedAgentLookup.NONE);
    }

    private static Jwt token() {
        return token("local", "svc");
    }

    private static Jwt token(String tenant, String subject) {
        return Jwt.withTokenValue("t").header("alg", "RS256").subject(subject).claim("tenant_id", tenant)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }

    private static String sendNonBlocking(String text) {
        return send(text).replace("\"params\":{", "\"params\":{\"configuration\":{\"blocking\":false},");
    }

    private static String rpc(String method, String taskId) {
        return "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"" + method + "\",\"params\":{\"id\":\"" + taskId + "\"}}";
    }

    private JsonNode handle(String body, Jwt jwt) {
        return adapter.handle("qa-engineer", body, jwt, null, null);
    }

    private static String send(String... texts) {
        var parts = new StringBuilder();
        for (String t : texts) {
            parts.append(parts.isEmpty() ? "" : ",").append("{\"kind\":\"text\",\"text\":\"").append(t).append("\"}");
        }
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"message/send\",\"params\":{\"message\":{\"kind\":\"message\","
                + "\"role\":\"user\",\"messageId\":\"m1\",\"parts\":[" + parts + "]}}}";
    }

    private JsonNode handle(String body) {
        return adapter.handle("qa-engineer", body, token(), null, null);
    }

    @Test
    void textPartsAreJoinedIntoOnePrompt() {
        when(runs.run(any(), any(), any(), any(), any(), any()))
                .thenReturn(new ConfiguredDefinitionAgent.Response("qa-engineer", "1", "h", "t", "done"));

        handle(send("first", "second"));

        verify(runs).run(eq("local"), eq("qa-engineer"), any(), any(), eq("first\nsecond"), any());
    }

    @Test
    void aTooLongMessageIsRejectedBeforeTheAgentRuns() {
        var reply = handle(send("x".repeat(A2AProtocol.MAX_MESSAGE_CHARS + 1)));

        assertThat(reply.path("error").path("message").asString()).isEqualTo("Message too long");
        verify(runs, never()).run(any(), any(), any(), any(), any(), any());
    }

    @Test
    void anUnavailableDefinitionIsATransientInternalError() {
        when(runs.run(any(), any(), any(), any(), any(), any()))
                .thenThrow(new AgentResolutionException(ResolutionFailure.UNAVAILABLE, "LiteLLM down"));

        var error = handle(send("hi")).path("error");

        assertThat(error.path("code").asInt()).isEqualTo(A2AProtocol.INTERNAL_ERROR);
        assertThat(error.path("data").path("reason").asString()).isEqualTo("UNAVAILABLE");
    }

    @Test
    void aGuardrailBlockAndAnUnexpectedFailureNeverEchoTheirDetails() {
        when(runs.run(any(), any(), any(), any(), any(), any()))
                .thenThrow(new GuardRailViolationException("pii-protection", "BSN 111222333", ValidationSeverity.CRITICAL))
                .thenThrow(new IllegalStateException("secret internals"));

        var blocked = handle(send("hi")).path("error");
        var failed = handle(send("hi")).path("error");

        assertThat(blocked.path("data").path("reason").asString()).isEqualTo("GUARDRAIL_VIOLATION");
        assertThat(blocked.toString()).doesNotContain("111222333");
        assertThat(failed.path("code").asInt()).isEqualTo(A2AProtocol.INTERNAL_ERROR);
        assertThat(failed.toString()).doesNotContain("secret internals");
    }

    @Test
    void aNonBlockingSendReturnsASubmittedTaskWithoutRunningTheAgentInline() {
        var reply = handle(sendNonBlocking("hi"));

        var task = reply.path("result");
        assertThat(task.path("kind").asString()).isEqualTo("task");
        assertThat(task.path("id").asString()).isNotBlank();
        assertThat(task.path("contextId").asString()).isNotBlank();
        assertThat(task.path("status").path("state").asString()).isEqualTo("submitted");
        verify(runs, never()).run(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void aPolledTaskCarriesTheReplyAsAnArtifactOnceCompleted() {
        when(runs.run(eq("local"), eq("qa-engineer"), any(), any(), eq("hi"), any(), any()))
                .thenReturn(new ConfiguredDefinitionAgent.Response("qa-engineer", "1.2.0", "hash", "trace", "done"));
        String id = handle(sendNonBlocking("hi")).path("result").path("id").asString();

        executor.runAll();
        var task = handle(rpc("tasks/get", id)).path("result");

        assertThat(task.path("status").path("state").asString()).isEqualTo("completed");
        assertThat(task.path("artifacts").path(0).path("parts").path(0).path("text").asString()).isEqualTo("done");
        assertThat(task.path("metadata").path("agentVersion").asString()).isEqualTo("1.2.0");
        assertThat(task.path("metadata").path("traceId").asString()).isEqualTo("trace");
    }

    @Test
    void aFailedTaskReportsTheSafeReasonOnly() {
        when(runs.run(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new GuardRailViolationException("pii-protection", "BSN 111222333", ValidationSeverity.CRITICAL));
        String id = handle(sendNonBlocking("hi")).path("result").path("id").asString();

        executor.runAll();
        var task = handle(rpc("tasks/get", id)).path("result");

        assertThat(task.path("status").path("state").asString()).isEqualTo("failed");
        assertThat(task.path("status").path("message").path("parts").path(0).path("text").asString())
                .isEqualTo("Request blocked by guardrail");
        assertThat(task.path("metadata").path("reason").asString()).isEqualTo("GUARDRAIL_VIOLATION");
        assertThat(task.toString()).doesNotContain("111222333");
    }

    @Test
    void aTaskIsCanceledOnceAndThenNotCancelable() {
        String id = handle(sendNonBlocking("hi")).path("result").path("id").asString();

        var canceled = handle(rpc("tasks/cancel", id));
        var again = handle(rpc("tasks/cancel", id));
        executor.runAll();

        assertThat(canceled.path("result").path("status").path("state").asString()).isEqualTo("canceled");
        assertThat(again.path("error").path("code").asInt()).isEqualTo(A2AProtocol.TASK_NOT_CANCELABLE);
        assertThat(handle(rpc("tasks/get", id)).path("result").path("status").path("state").asString())
                .isEqualTo("canceled");
        verify(runs, never()).run(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void anotherTenantOrCallerCannotSeeOrCancelTheTask() {
        String id = handle(sendNonBlocking("hi")).path("result").path("id").asString();

        assertThat(handle(rpc("tasks/get", id), token("other", "svc")).path("error").path("code").asInt())
                .isEqualTo(A2AProtocol.TASK_NOT_FOUND);
        assertThat(handle(rpc("tasks/get", id), token("local", "someone-else")).path("error").path("code").asInt())
                .isEqualTo(A2AProtocol.TASK_NOT_FOUND);
        assertThat(handle(rpc("tasks/cancel", id), token("local", "someone-else")).path("error").path("code").asInt())
                .isEqualTo(A2AProtocol.TASK_NOT_FOUND);
        assertThat(adapter.handle("software-developer", rpc("tasks/get", id), token(), null, null)
                .path("error").path("code").asInt()).isEqualTo(A2AProtocol.TASK_NOT_FOUND);
    }

    @Test
    void taskMethodsNeedATaskIdAndATenant() {
        assertThat(handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tasks/get\",\"params\":{}}")
                .path("error").path("code").asInt()).isEqualTo(A2AProtocol.INVALID_PARAMS);
        assertThat(handle(rpc("tasks/get", "x"), null).path("error").path("data").path("reason").asString())
                .isEqualTo("TENANT_FORBIDDEN");
        assertThat(handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tasks/cancel\"}")
                .path("error").path("code").asInt()).isEqualTo(A2AProtocol.INVALID_PARAMS);
        assertThat(handle(rpc("tasks/cancel", "x"), null).path("error").path("data").path("reason").asString())
                .isEqualTo("TENANT_FORBIDDEN");
    }

    @Test
    void blockingIsTheDefaultAndAnExplicitTrueStaysSynchronous() {
        when(runs.run(any(), any(), any(), any(), any(), any()))
                .thenReturn(new ConfiguredDefinitionAgent.Response("qa-engineer", "1", "h", "t", "done"));

        var reply = handle(send("hi").replace("\"params\":{", "\"params\":{\"configuration\":{\"blocking\":true},"));

        assertThat(reply.path("result").path("kind").asString()).isEqualTo("message");
        assertThat(executor.queued()).isZero();
    }

    @Test
    void tooManyActiveTasksIsATransientErrorAndRunsNothing() {
        for (int i = 0; i < 4; i++) {
            handle(sendNonBlocking("hi"));
        }

        var error = handle(sendNonBlocking("hi")).path("error");

        assertThat(error.path("code").asInt()).isEqualTo(A2AProtocol.INTERNAL_ERROR);
        assertThat(error.path("data").path("reason").asString()).isEqualTo("TOO_MANY_TASKS");
        assertThat(executor.queued()).isEqualTo(4);
    }

    @Test
    void aTaskAskedToStopRendersTheCooldownUntilItHasReallyStopped() {
        var reply = new java.util.concurrent.atomic.AtomicReference<JsonNode>();
        when(runs.run(any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            String id = reply.get().path("result").path("id").asString();
            var stopping = handle(rpc("tasks/cancel", id)); // the run is "in its model call"
            Thread.interrupted();
            reply.set(stopping);
            return new ConfiguredDefinitionAgent.Response("qa-engineer", "1", "h", "t", "late");
        });
        reply.set(handle(sendNonBlocking("hi")));

        executor.runAll();

        var task = reply.get().path("result");
        assertThat(task.path("status").path("state").asString()).isEqualTo("working");
        assertThat(task.path("metadata").path("stopping").asString()).isEqualTo("CANCEL_REQUESTED");
        assertThat(task.path("metadata").path("stopRequestedAt").asString()).isNotBlank();
        assertThat(task.path("status").path("message").path("parts").path(0).path("text").asString())
                .contains("Cancel requested");
        String id = task.path("id").asString();
        assertThat(handle(rpc("tasks/get", id)).path("result").path("status").path("state").asString())
                .isEqualTo("canceled");
    }

    @Test
    void aShuttingDownRuntimeRefusesNewTasksWithItsOwnReason() {
        store.stop();

        var error = handle(sendNonBlocking("hi")).path("error");

        assertThat(error.path("data").path("reason").asString()).isEqualTo("RUNTIME_SHUTTING_DOWN");
    }

    @Test
    void aShutdownCooldownIsRenderedWithItsOwnMessage() {
        var seen = new java.util.concurrent.atomic.AtomicReference<JsonNode>();
        var reply = new java.util.concurrent.atomic.AtomicReference<JsonNode>();
        when(runs.run(any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            db.jdbc.sql("UPDATE a2a_tasks SET stopping_reason = 'RUNTIME_SHUTDOWN', stop_requested_at = updated_at")
                    .update();
            seen.set(handle(rpc("tasks/get", reply.get().path("result").path("id").asString())));
            return new ConfiguredDefinitionAgent.Response("qa-engineer", "1", "h", "t", "done");
        });
        reply.set(handle(sendNonBlocking("hi")));

        executor.runAll();

        var task = seen.get().path("result");
        assertThat(task.path("metadata").path("stopping").asString()).isEqualTo("RUNTIME_SHUTDOWN");
        assertThat(task.path("status").path("message").path("parts").path(0).path("text").asString())
                .contains("shutting down");
    }

    @Test
    void aTaskStoreOutageIsARetryableErrorWithoutDetails() {
        db.jdbc.sql("DROP TABLE a2a_tasks").update();

        var send = handle(sendNonBlocking("hi")).path("error");
        var get = handle(rpc("tasks/get", "x")).path("error");
        var cancel = handle(rpc("tasks/cancel", "x")).path("error");

        for (var error : java.util.List.of(send, get, cancel)) {
            assertThat(error.path("code").asInt()).isEqualTo(A2AProtocol.INTERNAL_ERROR);
            assertThat(error.path("data").path("reason").asString()).isEqualTo("TASK_STORE_UNAVAILABLE");
            assertThat(error.toString()).doesNotContain("A2A_TASKS");
        }
    }

    @Test
    void aCallerWithoutAUsableIdentityOrWithAnOversizedContextIsRefused() {
        var anonymous = Jwt.withTokenValue("t").header("alg", "RS256").claim("tenant_id", "local")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        var longSubject = token("local", "s".repeat(A2AInboundAdapter.MAX_SUBJECT_CHARS + 1));
        var longTenant = token("t".repeat(A2AInboundAdapter.MAX_TENANT_CHARS + 1), "svc");

        for (var jwt : java.util.List.of(anonymous, longSubject, longTenant)) {
            assertThat(handle(sendNonBlocking("hi"), jwt).path("error").path("data").path("reason").asString())
                    .isEqualTo("TENANT_FORBIDDEN");
            assertThat(handle(rpc("tasks/get", "x"), jwt).path("error").path("data").path("reason").asString())
                    .isEqualTo("TENANT_FORBIDDEN");
            assertThat(handle(rpc("tasks/cancel", "x"), jwt).path("error").path("data").path("reason").asString())
                    .isEqualTo("TENANT_FORBIDDEN");
        }
        String longContext = sendNonBlocking("hi").replace("\"messageId\":\"m1\"",
                "\"messageId\":\"m1\",\"contextId\":\"" + "c".repeat(A2AInboundAdapter.MAX_CONTEXT_ID_CHARS + 1) + "\"");
        assertThat(handle(longContext).path("error").path("code").asInt()).isEqualTo(A2AProtocol.INVALID_PARAMS);
    }

    @Test
    void theClientIdIsTheOwnerWhenTheTokenHasNoSubject() {
        var client = Jwt.withTokenValue("t").header("alg", "RS256").claim("tenant_id", "local").claim("azp", "engine")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();

        String id = handle(sendNonBlocking("hi"), client).path("result").path("id").asString();

        assertThat(handle(rpc("tasks/get", id), client).path("result").path("id").asString()).isEqualTo(id);
    }
}
