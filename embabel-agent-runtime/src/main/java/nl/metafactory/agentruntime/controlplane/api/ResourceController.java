package nl.metafactory.agentruntime.controlplane.api;

import io.modelcontextprotocol.spec.McpSchema;
import nl.metafactory.agentruntime.controlplane.agent.A2aRegistry;
import nl.metafactory.agentruntime.controlplane.llm.ProviderProbe;
import nl.metafactory.agentruntime.controlplane.mcp.McpConnections;
import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import nl.metafactory.agentruntime.controlplane.resource.ResourceDocument;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceService;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.spec.McpServerSpec;
import nl.metafactory.agentruntime.definitionfiles.DefinitionFileController;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;

/** The typed resources. Never returns the value of a secret. */
@RestController
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.enabled", havingValue = "true")
@RequestMapping(DefinitionFileController.BASE + "/resources")
public class ResourceController {

    /** @param hasValue for a secret: whether its value can be found; otherwise null */
    public record ResourceView(ResourceDocument resource, List<String> usedBy, Boolean hasValue) {
    }

    public record McpTool(String name, String description) {
    }

    public record McpCheck(boolean ok, List<McpTool> tools, String error) {
    }

    private final ResourceStore store;
    private final ResourceService service;
    private final SecretResolver secrets;
    private final ProviderProbe providers;
    private final McpConnections mcp;
    private final A2aRegistry a2a;

    public ResourceController(ResourceStore store, ResourceService service, SecretResolver secrets,
                              ProviderProbe providers, McpConnections mcp, A2aRegistry a2a) {
        this.store = store;
        this.service = service;
        this.secrets = secrets;
        this.providers = providers;
        this.mcp = mcp;
        this.a2a = a2a;
    }

    @GetMapping("/{kind}")
    public List<ResourceDocument> list(@PathVariable String kind) {
        return store.list(kind(kind));
    }

    @GetMapping("/{kind}/{id}")
    public ResourceView get(@PathVariable String kind, @PathVariable String id) {
        return view(kind(kind), store.get(kind(kind), id));
    }

    @PostMapping("/{kind}")
    @ResponseStatus(HttpStatus.CREATED)
    public ResourceView create(@PathVariable String kind, @RequestBody ResourceService.Change change, Principal user) {
        return view(kind(kind), service.create(kind(kind), change, user.getName()));
    }

    @PutMapping("/{kind}/{id}")
    public ResourceView update(@PathVariable String kind, @PathVariable String id,
                               @RequestBody ResourceService.Change change, Principal user) {
        return view(kind(kind), service.update(kind(kind), id, change, user.getName()));
    }

    @DeleteMapping("/{kind}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String kind, @PathVariable String id,
                       @RequestParam(required = false) String revision, Principal user) {
        service.delete(kind(kind), id, revision, user.getName());
    }

    @PostMapping("/llm-providers/{id}/check")
    public ProviderProbe.Result checkProvider(@PathVariable String id) {
        return providers.check(valid(ResourceKind.LLM_PROVIDER, id));
    }

    @PostMapping("/mcp-servers/{id}/check")
    public McpCheck checkServer(@PathVariable String id) {
        var server = valid(ResourceKind.MCP_SERVER, id);
        try {
            return new McpCheck(true, mcp.tools(id, server.spec(McpServerSpec.class), true).stream()
                    .map(ResourceController::tool).toList(), null);
        } catch (McpConnections.McpUnavailableException e) {
            return new McpCheck(false, List.of(), e.getMessage());
        }
    }

    @PostMapping("/a2a-agents/{id}/check")
    public A2aRegistry.Discovery checkAgent(@PathVariable String id) {
        return a2a.discover(valid(ResourceKind.A2A_AGENT, id));
    }

    private static McpTool tool(McpSchema.Tool tool) {
        return new McpTool(tool.name(), tool.description());
    }

    private ResourceView view(ResourceKind kind, ResourceDocument document) {
        return new ResourceView(document, service.users(kind, document.id()),
                kind == ResourceKind.SECRET ? secrets.available(document.id()) : null);
    }

    private ResourceDocument valid(ResourceKind kind, String id) {
        var document = store.get(kind, id);
        if (document.problem() != null) {
            throw ControlPlaneException.invalid(document.problem());
        }
        return document;
    }

    private static ResourceKind kind(String kind) {
        return ResourceKind.of(kind).orElseThrow(() -> ControlPlaneException.notFound("Kind " + kind));
    }
}
