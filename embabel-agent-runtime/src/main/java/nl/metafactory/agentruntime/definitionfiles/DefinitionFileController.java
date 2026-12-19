package nl.metafactory.agentruntime.definitionfiles;

import nl.metafactory.agentruntime.controlplane.history.AuditLog;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceService;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.registration.RuntimeIdentityProperties;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
import java.util.stream.Stream;

/** The API of the management frontend. Reading needs the viewer role, changing the admin role (SecurityConfig). */
@RestController
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.enabled", havingValue = "true")
@RequestMapping(DefinitionFileController.BASE)
public class DefinitionFileController {

    public static final String BASE = "/api/management";

    public record KindSummary(String kind, int count) {
    }

    public record RuntimeInfo(String id, String name, boolean writable, List<KindSummary> kinds) {
    }

    public record CreateRequest(String id, String content) {
    }

    public record UpdateRequest(String content, String revision) {
    }

    public record ErrorBody(String code, String message) {
    }

    private final DefinitionFileStore store;
    private final RuntimeIdentityProperties identity;
    private final ResourceStore resources;
    private final ResourceService resourceService;
    private final AuditLog audit;

    public DefinitionFileController(DefinitionFileStore store, RuntimeIdentityProperties identity,
                                    ResourceStore resources, ResourceService resourceService, AuditLog audit) {
        this.resources = resources;
        this.resourceService = resourceService;
        this.audit = audit;
        this.store = store;
        this.identity = identity;
    }

    @GetMapping("/info")
    public RuntimeInfo info() {
        return new RuntimeInfo(identity.getId(), identity.getName(), store.writable(), Stream.concat(
                Stream.of(DefinitionKind.values()).map(kind -> new KindSummary(kind.directory(), store.list(kind).size())),
                Stream.of(ResourceKind.values())
                        .map(kind -> new KindSummary(kind.directory(), resources.list(kind).size()))).toList());
    }

    @GetMapping("/definitions/{kind}")
    public List<DefinitionFile> list(@PathVariable String kind) {
        return store.list(kind(kind));
    }

    @PostMapping("/definitions/{kind}")
    @ResponseStatus(HttpStatus.CREATED)
    public DefinitionFile create(@PathVariable String kind, @RequestBody CreateRequest request, Principal user) {
        var created = store.create(kind(kind), request.id(), request.content());
        audit("created", kind, created.id(), user);
        return created;
    }

    @GetMapping("/definitions/{kind}/{id}")
    public DefinitionFile get(@PathVariable String kind, @PathVariable String id) {
        return store.get(kind(kind), id);
    }

    @PutMapping("/definitions/{kind}/{id}")
    public DefinitionFile update(@PathVariable String kind, @PathVariable String id, @RequestBody UpdateRequest request,
                                 Principal user) {
        var updated = store.update(kind(kind), id, request.content(), request.revision());
        audit("updated", kind, id, user);
        return updated;
    }

    @DeleteMapping("/definitions/{kind}/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String kind, @PathVariable String id,
                       @RequestParam(required = false) String revision, Principal user) {
        resourceService.requireFileUnused(kind(kind) == DefinitionKind.SKILLS, id);
        store.delete(kind(kind), id, revision);
        audit("deleted", kind, id, user);
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> failed(DefinitionFileException e) {
        return ResponseEntity.status(e.status()).body(new ErrorBody(e.code(), e.getMessage()));
    }

    /** A symlink where a folder or file of the definition root should be. */
    @ExceptionHandler
    ResponseEntity<ErrorBody> refused(InvalidDefinitionException e) {
        return ResponseEntity.badRequest().body(new ErrorBody("DEFINITION_INVALID", e.getMessage()));
    }

    private static DefinitionKind kind(String kind) {
        return DefinitionKind.of(kind).orElseThrow(() -> new DefinitionFileException(HttpStatus.NOT_FOUND,
                "KIND_NOT_FOUND", "Unknown kind of definition"));
    }

    private void audit(String action, String kind, String id, Principal user) {
        audit.record(user.getName(), action, kind, id, null);
    }
}
