package nl.metafactory.agentruntime.a2a;

import nl.metafactory.agentruntime.gitworkspace.GitWorkspaceProperties;
import nl.metafactory.agentruntime.management.AgentServiceClient;
import nl.metafactory.agentruntime.workflowrun.WorkflowRunScope;
import nl.metafactory.agentruntime.workflowrun.WorkflowRunScopeResolver;
import nl.metafactory.common.agentruntime.AgentRuntimeApi;

import com.embabel.agent.api.validation.guardrails.GuardRailViolationException;
import nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.model.ResolutionFailure;
import nl.metafactory.agentruntime.definition.resolver.PublishedAgentLookup;
import nl.metafactory.agentruntime.definition.runtime.AgentRunService;
import nl.metafactory.agentruntime.definition.runtime.ConfiguredDefinitionAgent;
import nl.metafactory.agentruntime.definition.runtime.RunCancellation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;
import java.util.UUID;

@RestController
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.a2a.enabled", havingValue = "true")
public class A2AInboundAdapter {

    private static final Logger log = LoggerFactory.getLogger(A2AInboundAdapter.class);

    private final AgentRunService runs;
    private final AgentDefinitionProperties properties;
    private final WorkflowRunScopeResolver runScopes;
    private final GitWorkspaceProperties gitWorkspaceProperties;
    private final A2ATaskStore tasks;
    private final PublishedAgentLookup published;
    private final JsonMapper json = JsonMapper.builder().build();

    static final int MAX_CONTEXT_ID_CHARS = 256;
    static final int MAX_SUBJECT_CHARS = 256;
    static final int MAX_TENANT_CHARS = 128;

    public A2AInboundAdapter(AgentRunService runs, AgentDefinitionProperties properties,
                             WorkflowRunScopeResolver runScopes, GitWorkspaceProperties gitWorkspaceProperties,
                             A2ATaskStore tasks, PublishedAgentLookup published) {
        this.published = published;
        this.runs = runs;
        this.tasks = tasks;
        this.properties = properties;
        this.runScopes = runScopes;
        this.gitWorkspaceProperties = gitWorkspaceProperties;
    }

    @PostMapping(path = "/a2a/{agentId}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public JsonNode handle(@PathVariable String agentId, @RequestBody String body,
                           @AuthenticationPrincipal Jwt jwt,
                           @RequestHeader(name = "traceparent", required = false) String traceparent,
                           @RequestHeader(name = AgentRuntimeApi.WORKFLOW_RUN_HEADER, required = false) String workflowRunId) {
        JsonNode request;
        try {
            request = json.readTree(body);
        } catch (JacksonException e) {
            return error(null, A2AProtocol.PARSE_ERROR, "Parse error", null);
        }
        JsonNode id = request == null ? null : request.get("id");
        if (request == null || !request.isObject() || !"2.0".equals(text(request, "jsonrpc"))
                || !(request.get("method") instanceof JsonNode m && m.isString())
                || (id != null && !(id.isString() || id.isIntegralNumber() || id.isNull()))) {
            return error(id, A2AProtocol.INVALID_REQUEST, "Invalid Request", null);
        }
        String method = request.get("method").asString();
        return switch (method) {
            case A2AProtocol.MESSAGE_SEND -> send(agentId, id, request.get("params"), jwt, traceparent,
                    workflowOf(workflowRunId, jwt, agentId));
            case A2AProtocol.TASKS_GET -> getTask(agentId, id, request.get("params"), jwt);
            case A2AProtocol.TASKS_CANCEL -> cancelTask(agentId, id, request.get("params"), jwt);
            case A2AProtocol.MESSAGE_STREAM, "tasks/resubscribe", "tasks/pushNotificationConfig/set",
                 "tasks/pushNotificationConfig/get", "tasks/pushNotificationConfig/list",
                 "tasks/pushNotificationConfig/delete", "agent/getAuthenticatedExtendedCard" ->
                    error(id, A2AProtocol.UNSUPPORTED_OPERATION, "This operation is not supported", null);
            default -> error(id, A2AProtocol.METHOD_NOT_FOUND, "Method not found", null);
        };
    }

    private WorkflowRunScope workflowOf(String workflowRunId, Jwt jwt, String agentId) {
        if (workflowRunId == null || workflowRunId.isBlank()) {
            return null;
        }
        String caller = jwt == null ? null : jwt.getClaimAsString("azp");
        if (caller == null || !caller.equals(gitWorkspaceProperties.getEngineA2aClientId())) {
            log.warn("a2a.workflow-run.ignored agentId={} reason=caller-not-engine", agentId);
            return null;
        }
        try {
            return runScopes.find(workflowRunId).orElse(null);
        } catch (AgentServiceClient.ManagementUnavailableException e) {
            log.warn("a2a.workflow-run.ignored agentId={} reason=scope-unavailable", agentId);
            return null;
        }
    }

    private JsonNode send(String agentId, JsonNode id, JsonNode params, Jwt jwt, String traceparent,
                          WorkflowRunScope workflow) {
        JsonNode message = params == null ? null : params.get("message");
        if (message == null || !message.isObject() || !"user".equals(text(message, "role"))
                || !(message.get("parts") instanceof JsonNode parts) || !parts.isArray() || parts.isEmpty()) {
            return error(id, A2AProtocol.INVALID_PARAMS, "params.message must be a user message with parts", null);
        }
        var text = new StringBuilder();
        for (JsonNode part : message.get("parts")) {
            if (!"text".equals(text(part, "kind")) || text(part, "text") == null) {
                return error(id, A2AProtocol.CONTENT_TYPE_NOT_SUPPORTED, "Only text parts are supported", null);
            }
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(text(part, "text"));
        }
        if (text.length() > A2AProtocol.MAX_MESSAGE_CHARS) {
            return error(id, A2AProtocol.INVALID_PARAMS, "Message too long", null);
        }
        String tenant = tenantOf(jwt, agentId);
        if (tenant == null) {
            return tenantForbidden(id);
        }
        String principal = jwt.getClaimAsString("preferred_username") != null
                ? jwt.getClaimAsString("preferred_username") : jwt.getSubject();
        String caller = principal == null ? "unknown" : principal;
        String contextId = text(message, "contextId");
        if (contextId != null && contextId.length() > MAX_CONTEXT_ID_CHARS) {
            return error(id, A2AProtocol.INVALID_PARAMS, "contextId too long", null);
        }
        try {
            if (published.card(tenant, agentId).filter(card -> !card.a2a()).isPresent()) {
                return error(id, A2AProtocol.INVALID_REQUEST, "Request not permitted", Map.of("reason", "NOT_PUBLISHED"));
            }
        } catch (AgentResolutionException e) {
            var failure = classify(agentId, e);
            return error(id, failure.code(), failure.message(), Map.of("reason", failure.reason()));
        }
        if (!blocking(params)) {
            return submit(agentId, id, jwt, tenant, contextId,
                    cancellation -> runs.run(tenant, agentId, caller, traceparent, text.toString(), workflow,
                            cancellation));
        }
        try {
            var response = runs.run(tenant, agentId, caller, traceparent, text.toString(), workflow);
            return envelope(id).set("result", agentMessage(response.text(), contextId, null, response));
        } catch (RuntimeException e) {
            var failure = classify(agentId, e);
            return error(id, failure.code(), failure.message(),
                    failure.reason() == null ? null : Map.of("reason", failure.reason()));
        }
    }

    /** A2A 0.3 {@code MessageSendConfiguration.blocking}: absent means blocking, as before tasks existed. */
    private static boolean blocking(JsonNode params) {
        JsonNode value = params.path("configuration").get("blocking");
        return value == null || !value.isBoolean() || value.asBoolean();
    }

    private JsonNode submit(String agentId, JsonNode id, Jwt jwt, String tenant, String contextId,
                            java.util.function.Function<RunCancellation, ConfiguredDefinitionAgent.Response> work) {
        var owner = ownerOf(tenant, jwt);
        if (owner == null) {
            return tenantForbidden(id);
        }
        return storeCall(id, () -> tasks.submit(owner, agentId, contextId, work, e -> classify(agentId, e))
                .<JsonNode>map(task -> envelope(id).set("result", task(task)))
                .orElseGet(() -> tasks.isRunning()
                        ? error(id, A2AProtocol.INTERNAL_ERROR, "Too many active tasks; retry later",
                        Map.of("reason", "TOO_MANY_TASKS"))
                        : error(id, A2AProtocol.INTERNAL_ERROR, "Agent runtime is shutting down; retry later",
                        Map.of("reason", "RUNTIME_SHUTTING_DOWN"))));
    }

    /** A task store (database) outage is a retryable JSON-RPC error, never an HTTP 500 with details. */
    private JsonNode storeCall(JsonNode id, java.util.function.Supplier<JsonNode> call) {
        try {
            return call.get();
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("a2a.task.store.unavailable error={}", e.getClass().getSimpleName());
            return error(id, A2AProtocol.INTERNAL_ERROR, "Task store temporarily unavailable",
                    Map.of("reason", "TASK_STORE_UNAVAILABLE"));
        }
    }

    private JsonNode getTask(String agentId, JsonNode id, JsonNode params, Jwt jwt) {
        String tenant = tenantOf(jwt, agentId);
        if (tenant == null) {
            return tenantForbidden(id);
        }
        String taskId = text(params, "id");
        if (taskId == null) {
            return error(id, A2AProtocol.INVALID_PARAMS, "params.id is required", null);
        }
        var owner = ownerOf(tenant, jwt);
        if (owner == null) {
            return tenantForbidden(id);
        }
        return storeCall(id, () -> tasks.get(owner, agentId, taskId)
                .<JsonNode>map(task -> envelope(id).set("result", task(task)))
                .orElseGet(() -> error(id, A2AProtocol.TASK_NOT_FOUND, "Task not found", null)));
    }

    private JsonNode cancelTask(String agentId, JsonNode id, JsonNode params, Jwt jwt) {
        String tenant = tenantOf(jwt, agentId);
        if (tenant == null) {
            return tenantForbidden(id);
        }
        String taskId = text(params, "id");
        if (taskId == null) {
            return error(id, A2AProtocol.INVALID_PARAMS, "params.id is required", null);
        }
        var owner = ownerOf(tenant, jwt);
        if (owner == null) {
            return tenantForbidden(id);
        }
        return storeCall(id, () -> switch (tasks.cancel(owner, agentId, taskId)) {
            case A2ATaskStore.CancelOutcome.Accepted a -> envelope(id).set("result", task(a.task()));
            case A2ATaskStore.CancelOutcome.NotCancelable n ->
                    error(id, A2AProtocol.TASK_NOT_CANCELABLE, "Task cannot be canceled: it is " + n.task().state().wire(),
                            null);
            case A2ATaskStore.CancelOutcome.NotFound f -> error(id, A2AProtocol.TASK_NOT_FOUND, "Task not found", null);
        });
    }

    private String tenantOf(Jwt jwt, String agentId) {
        String tenant = jwt == null ? null : jwt.getClaimAsString(properties.getTenantClaim());
        if (tenant == null || tenant.isBlank()) {
            log.warn("a2a.request.rejected agentId={} reason=missing-tenant-claim", agentId);
            return null;
        }
        return tenant;
    }

    private JsonNode tenantForbidden(JsonNode id) {
        return error(id, A2AProtocol.INVALID_REQUEST, "Request not permitted", Map.of("reason", "TENANT_FORBIDDEN"));
    }

    /**
     * Tasks belong to the tenant and the calling identity (token subject, else client id) that created them. Null when
     * the token carries no usable identity: such a caller cannot own tasks.
     */
    private static A2ATaskStore.Owner ownerOf(String tenant, Jwt jwt) {
        String subject = jwt.getSubject() != null ? jwt.getSubject() : jwt.getClaimAsString("azp");
        if (subject == null || subject.isBlank() || subject.length() > MAX_SUBJECT_CHARS
                || tenant.length() > MAX_TENANT_CHARS) {
            return null;
        }
        return new A2ATaskStore.Owner(tenant, subject);
    }

    /** Maps a failed run to a caller-safe error; exception details are logged by class name only, never returned. */
    private A2ATaskStore.Failure classify(String agentId, RuntimeException e) {
        return switch (e) {
            case AgentResolutionException r when r.failure() == ResolutionFailure.UNAVAILABLE ->
                    new A2ATaskStore.Failure(A2AProtocol.INTERNAL_ERROR, "Agent definition temporarily unavailable",
                            r.failure().name());
            case AgentResolutionException r ->
                    new A2ATaskStore.Failure(A2AProtocol.INVALID_REQUEST, "Request not permitted", r.failure().name());
            case GuardRailViolationException g -> {
                log.warn("a2a.request.blocked agentId={} guard={}", agentId, g.getGuard());
                yield new A2ATaskStore.Failure(A2AProtocol.INVALID_REQUEST, "Request blocked by guardrail",
                        "GUARDRAIL_VIOLATION");
            }
            default -> {
                log.error("a2a.request.failed agentId={} error={}", agentId, e.getClass().getSimpleName());
                yield new A2ATaskStore.Failure(A2AProtocol.INTERNAL_ERROR, "Internal error", null);
            }
        };
    }

    /**
     * A2A 0.3 {@code Task}. A completed task carries the reply as one text artifact (and the run metadata); a failed
     * task carries the caller-safe error as its status message, with the reason in the task metadata.
     */
    private ObjectNode task(A2ATaskStore.Snapshot task) {
        ObjectNode node = json.createObjectNode();
        node.put("kind", "task");
        node.put("id", task.id());
        node.put("contextId", task.contextId());
        ObjectNode status = node.putObject("status");
        status.put("state", task.state().wire());
        status.put("timestamp", task.updatedAt().toString());
        ObjectNode meta = node.putObject("metadata");
        meta.put("agentId", task.agentId());
        if (task.response() != null) {
            var r = task.response();
            meta.put("agentVersion", r.version());
            meta.put("contentHash", r.contentHash());
            meta.put("traceId", r.traceId());
            ObjectNode artifact = node.putArray("artifacts").addObject();
            artifact.put("artifactId", UUID.randomUUID().toString());
            artifact.put("name", "response");
            ObjectNode part = artifact.putArray("parts").addObject();
            part.put("kind", "text");
            part.put("text", r.text());
        }
        if (task.stopping()) {
            // still working, but asked to stop: callers show the cooldown until the run has really stopped
            status.set("message", agentMessage(stoppingMessage(task.stoppingReason()), task.contextId(), task.id(), null));
            meta.put("stopping", task.stoppingReason());
            meta.put("stopRequestedAt", task.stopRequestedAt().toString());
        }
        if (task.failure() != null) {
            status.set("message", agentMessage(task.failure().message(), task.contextId(), task.id(), null));
            meta.put("errorCode", task.failure().code());
            if (task.failure().reason() != null) {
                meta.put("reason", task.failure().reason());
            }
        }
        return node;
    }

    private static String stoppingMessage(String reason) {
        return A2ATaskStore.RUNTIME_SHUTDOWN.equals(reason)
                ? "The agent runtime is shutting down; the run gets a short grace period to finish"
                : "Cancel requested; the agent stops after its current model call";
    }

    private ObjectNode agentMessage(String text, String contextId, String taskId,
                                    ConfiguredDefinitionAgent.Response response) {
        ObjectNode result = json.createObjectNode();
        result.put("kind", "message");
        result.put("role", "agent");
        result.put("messageId", UUID.randomUUID().toString());
        if (contextId != null) {
            result.put("contextId", contextId);
        }
        if (taskId != null) {
            result.put("taskId", taskId);
        }
        var part = result.putArray("parts").addObject();
        part.put("kind", "text");
        part.put("text", text);
        if (response != null) {
            var meta = result.putObject("metadata");
            meta.put("agentId", response.agentId());
            meta.put("agentVersion", response.version());
            meta.put("contentHash", response.contentHash());
            meta.put("traceId", response.traceId());
        }
        return result;
    }

    private ObjectNode envelope(JsonNode id) {
        ObjectNode node = json.createObjectNode();
        node.put("jsonrpc", "2.0");
        if (id == null) {
            node.putNull("id");
        } else {
            node.set("id", id);
        }
        return node;
    }

    private JsonNode error(JsonNode id, int code, String message, Map<String, String> data) {
        ObjectNode node = envelope(id);
        ObjectNode err = node.putObject("error");
        err.put("code", code);
        err.put("message", message);
        if (data != null) {
            var d = err.putObject("data");
            data.forEach(d::put);
        }
        return node;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return v != null && v.isString() ? v.asString() : null;
    }
}
