package nl.metafactory.agentruntime.controlplane.resource;

import nl.metafactory.agentruntime.controlplane.history.AuditLog;
import nl.metafactory.agentruntime.controlplane.secret.SecretVault;
import nl.metafactory.agentruntime.controlplane.spec.AgentBindingSpec;
import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec.Reference;
import nl.metafactory.agentruntime.controlplane.spec.SecretSpec;
import nl.metafactory.common.agentdefinition.Identifiers;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

/** Changes to resources: valid, based on what the user saw, recorded, and never breaking something in use. */
public class ResourceService {

    /** @param secretValue only for a stored secret; null keeps the value */
    public record Change(ResourceMetadata metadata, JsonNode spec, String notes, String revision, String secretValue) {
    }

    private final ResourceStore store;
    private final ResourceCodec codec;
    private final SecretVault vault;
    private final AuditLog audit;
    private final Set<String> builtInGuardrails;
    /** Agents with an active version that contains the resource. */
    private final BiFunction<ResourceKind, String, List<String>> activeUsers;

    public ResourceService(ResourceStore store, ResourceCodec codec, SecretVault vault, AuditLog audit,
                           Set<String> builtInGuardrails, BiFunction<ResourceKind, String, List<String>> activeUsers) {
        this.store = store;
        this.codec = codec;
        this.vault = vault;
        this.audit = audit;
        this.builtInGuardrails = builtInGuardrails;
        this.activeUsers = activeUsers;
    }

    public synchronized ResourceDocument create(ResourceKind kind, Change change, String principal) {
        var metadata = requireMetadata(change);
        if (!Identifiers.isSlug(metadata.name())) {
            throw ControlPlaneException.invalid("the name must be lowercase words joined by hyphens (max "
                    + Identifiers.MAX_LENGTH + " characters)");
        }
        if (store.find(kind, metadata.name()).isPresent()
                || kind == ResourceKind.GUARDRAIL && builtInGuardrails.contains(metadata.name())) {
            throw ControlPlaneException.conflict("RESOURCE_EXISTS", kind.documentKind() + " " + metadata.name()
                    + " already exists");
        }
        return write(kind, change, "created", principal);
    }

    public synchronized ResourceDocument update(ResourceKind kind, String id, Change change, String principal) {
        requireRevision(store.get(kind, id), change.revision());
        if (!id.equals(requireMetadata(change).name())) {
            throw ControlPlaneException.invalid("the name cannot be changed");
        }
        return write(kind, change, "updated", principal);
    }

    public synchronized void delete(ResourceKind kind, String id, String revision, String principal) {
        requireRevision(store.get(kind, id), revision);
        requireUnused(users(kind, id));
        store.delete(kind, id);
        if (kind == ResourceKind.SECRET) {
            vault.delete(id);
        }
        audit.record(principal, "deleted", kind.directory(), id, null);
    }

    /** Where a resource is used, as {@code <kind>/<id>}. */
    public List<String> users(ResourceKind kind, String id) {
        var users = new ArrayList<String>();
        for (ResourceKind other : ResourceKind.values()) {
            for (var document : store.list(other)) {
                if (document.typed() != null && document.typed().references().contains(new Reference(kind, id))) {
                    users.add(other.directory() + "/" + document.id());
                }
            }
        }
        activeUsers.apply(kind, id).forEach(agent -> users.add("active-agent/" + agent));
        return users;
    }

    /** Refuses to delete an agent or skill file a binding needs. */
    public void requireFileUnused(boolean skill, String id) {
        requireUnused(store.list(ResourceKind.AGENT_BINDING).stream().filter(document -> document.typed() != null)
                .filter(document -> {
                    var binding = document.spec(AgentBindingSpec.class);
                    return skill ? binding.skills().contains(id) : binding.agentRef().equals(id);
                }).map(document -> ResourceKind.AGENT_BINDING.directory() + "/" + document.id()).toList());
    }

    private static void requireUnused(List<String> users) {
        if (!users.isEmpty()) {
            throw ControlPlaneException.conflict("RESOURCE_IN_USE", String.join(", ", users));
        }
    }

    private ResourceDocument write(ResourceKind kind, Change change, String action, String principal) {
        var metadata = change.metadata();
        boolean stored;
        try {
            stored = codec.typed(kind, change.spec()) instanceof SecretSpec(var source, var key)
                    && source == SecretSpec.Source.STORED;
        } catch (InvalidDefinitionException e) {
            throw ControlPlaneException.invalid(e.getMessage());
        }
        boolean newValue = change.secretValue() != null && !change.secretValue().isBlank();
        if (stored && newValue) {
            vault.store(metadata.name(), change.secretValue());
        } else if (stored && !vault.has(metadata.name())) {
            throw ControlPlaneException.invalid("a stored secret needs a value");
        }
        var written = store.write(kind, metadata, change.spec(), change.notes());
        if (kind == ResourceKind.SECRET && !stored) {
            vault.delete(metadata.name());
        }
        audit.record(principal, action, kind.directory(), metadata.name(), newValue ? "with a new value" : null);
        return written;
    }

    private static ResourceMetadata requireMetadata(Change change) {
        if (change.metadata() == null || change.metadata().name() == null) {
            throw ControlPlaneException.invalid("metadata.name is required");
        }
        return change.metadata();
    }

    private static void requireRevision(ResourceDocument current, String revision) {
        if (!Objects.equals(current.revision(), revision)) {
            throw new ControlPlaneException(HttpStatus.CONFLICT, "DEFINITION_CHANGED",
                    "It was changed since it was opened");
        }
    }
}
