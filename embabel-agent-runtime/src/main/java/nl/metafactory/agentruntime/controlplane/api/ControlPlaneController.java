package nl.metafactory.agentruntime.controlplane.api;

import nl.metafactory.agentruntime.controlplane.agent.AgentPublishing;
import nl.metafactory.agentruntime.controlplane.agent.AgentVersions;
import nl.metafactory.agentruntime.controlplane.agent.Problem;
import nl.metafactory.agentruntime.controlplane.agent.PublishedAgents;
import nl.metafactory.agentruntime.controlplane.governance.Approvals;
import nl.metafactory.agentruntime.controlplane.history.AuditLog;
import nl.metafactory.agentruntime.controlplane.history.Executions;
import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.controlplane.llm.ProviderProbe;
import nl.metafactory.agentruntime.controlplane.mcp.McpConnections;
import nl.metafactory.agentruntime.controlplane.spec.AgentBindingSpec;
import nl.metafactory.agentruntime.controlplane.spec.McpServerSpec;
import nl.metafactory.agentruntime.definition.resolver.PublishedAgentLookup;
import nl.metafactory.agentruntime.definition.tool.ToolRegistry;
import nl.metafactory.agentruntime.definitionfiles.DefinitionFileController;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Publishing, trying out and watching agents. Reading needs the viewer role, the rest the admin role (SecurityConfig). */
@RestController
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.enabled", havingValue = "true")
@RequestMapping(DefinitionFileController.BASE)
public class ControlPlaneController {

    /** Reads that show prompts, answers, tool input or who did what. */
    public static final String[] ADMIN_ONLY = {DefinitionFileController.BASE + "/executions/*",
            DefinitionFileController.BASE + "/approvals", DefinitionFileController.BASE + "/audit"};

    public record NoteRequest(String note) {
    }

    public record StatusRequest(AgentVersions.Status status) {
    }

    /** @param version null: the files as they are now */
    public record TestRequest(Integer version, String tenant, String message) {
    }

    public record TestRun(String executionId) {
    }

    public record DecisionRequest(boolean approve, String comment) {
    }

    /** @param server the MCP server, or null for a tool of the runtime itself */
    public record ToolView(String id, String name, String server, String description, List<String> usedBy) {
    }

    public record ToolInventory(List<ToolView> tools, Map<String, String> unavailableServers) {
    }

    public record Dashboard(Map<String, Integer> executions, int pendingApprovals,
                            List<PublishedAgentLookup.Card> activeAgents, Map<String, ProviderProbe.Result> providers) {
    }

    private final ResourceStore resources;
    private final AgentPublishing publishing;
    private final AgentVersions versions;
    private final PublishedAgents published;
    private final Executions executions;
    private final Approvals approvals;
    private final AuditLog audit;
    private final ToolRegistry tools;
    private final McpConnections mcp;
    private final ProviderProbe providers;
    private final RuntimeSettings settings;

    public ControlPlaneController(ResourceStore resources, AgentPublishing publishing, AgentVersions versions,
                                  PublishedAgents published, Executions executions, Approvals approvals, AuditLog audit,
                                  ToolRegistry tools, McpConnections mcp, ProviderProbe providers,
                                  RuntimeSettings settings) {
        this.resources = resources;
        this.publishing = publishing;
        this.versions = versions;
        this.published = published;
        this.executions = executions;
        this.approvals = approvals;
        this.audit = audit;
        this.tools = tools;
        this.mcp = mcp;
        this.providers = providers;
        this.settings = settings;
    }

    @PostMapping("/agents/{id}/validation")
    public List<Problem> validate(@PathVariable String id) {
        return publishing.validate(id);
    }

    @GetMapping("/agents/{id}/versions")
    public List<AgentVersions.Version> versions(@PathVariable String id) {
        return versions.list(id);
    }

    @PostMapping("/agents/{id}/versions")
    public AgentPublishing.Publication createVersion(@PathVariable String id, @RequestBody NoteRequest request,
                                                     Principal user) {
        return publishing.createVersion(id, text(request.note()), user.getName());
    }

    @PostMapping("/agents/{id}/publication")
    public AgentPublishing.Publication publish(@PathVariable String id, @RequestBody NoteRequest request, Principal user) {
        return publishing.publish(id, text(request.note()), user.getName());
    }

    @PostMapping("/agents/{id}/versions/{version}/status")
    public AgentPublishing.Publication move(@PathVariable String id, @PathVariable int version,
                                            @RequestBody StatusRequest request, Principal user) {
        if (request.status() == null) {
            throw ControlPlaneException.invalid("status is required");
        }
        return publishing.move(id, version, request.status(), user.getName());
    }

    @PostMapping("/agents/{id}/test-runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TestRun test(@PathVariable String id, @RequestBody TestRequest request, Principal user) {
        if (request.message() == null || request.message().isBlank() || request.message().length() > 100_000) {
            throw ControlPlaneException.invalid("message is missing or too long");
        }
        return new TestRun(publishing.test(id, request.version(), request.tenant(), request.message(), user.getName()));
    }

    @GetMapping("/published-agents")
    public List<PublishedAgentLookup.Card> publishedAgents() {
        return published.cards();
    }

    @GetMapping("/tools")
    public ToolInventory tools() {
        var found = new ArrayList<ToolView>();
        var bindings = resources.list(ResourceKind.AGENT_BINDING).stream().filter(binding -> binding.typed() != null).toList();
        tools.ids().stream().sorted().forEach(id -> found.add(new ToolView(id, id, null,
                tools.find(id).orElseThrow().tool().getDefinition().getDescription(),
                bindings.stream().filter(binding -> binding.spec(AgentBindingSpec.class).tools().contains(id))
                        .map(binding -> binding.id()).toList())));
        var unavailable = new TreeMap<String, String>();
        for (var server : resources.list(ResourceKind.MCP_SERVER)) {
            if (!server.usable()) {
                continue;
            }
            try {
                for (var tool : mcp.tools(server.id(), server.spec(McpServerSpec.class), false)) {
                    found.add(new ToolView(McpConnections.toolId(server.id(), tool.name()), tool.name(), server.id(),
                            tool.description(), bindings.stream().filter(binding -> binding.spec(AgentBindingSpec.class)
                                    .mcpServers().stream().anyMatch(bound -> bound.serverRef().equals(server.id())
                                            && bound.allowedTools().contains(tool.name())))
                            .map(binding -> binding.id()).toList()));
                }
            } catch (McpConnections.McpUnavailableException e) {
                unavailable.put(server.id(), e.getMessage());
            }
        }
        return new ToolInventory(found, unavailable);
    }

    @GetMapping("/executions")
    public List<Executions.Execution> executions(@RequestParam(required = false) String agent) {
        return executions.list(agent);
    }

    @GetMapping("/executions/{id}")
    public Executions.Detail execution(@PathVariable String id) {
        return executions.get(id);
    }

    @GetMapping("/approvals")
    public List<Approvals.Approval> approvals() {
        return approvals.list();
    }

    @PostMapping("/approvals/{id}/decision")
    public Approvals.Approval decide(@PathVariable String id, @RequestBody DecisionRequest request, Principal user) {
        var decided = approvals.decide(id, request.approve(), user.getName(), text(request.comment()));
        audit.record(user.getName(), request.approve() ? "approved" : "rejected", "approvals", id,
                decided.toolId() + " for " + decided.agentId());
        return decided;
    }

    /** Fits its column. */
    private static String text(String note) {
        if (note != null && note.length() > 512) {
            throw ControlPlaneException.invalid("the text can be at most 512 characters");
        }
        return note;
    }

    @GetMapping("/audit")
    public List<AuditLog.Entry> audit() {
        return audit.list();
    }

    @GetMapping("/dashboard")
    public Dashboard dashboard() {
        return new Dashboard(executions.lastDay(), approvals.pending(), published.cards(), providers.latest());
    }

    @GetMapping("/settings")
    public RuntimeSettings settings() {
        return settings;
    }
}
