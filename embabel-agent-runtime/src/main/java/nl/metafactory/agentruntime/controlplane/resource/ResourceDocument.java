package nl.metafactory.agentruntime.controlplane.resource;

import com.fasterxml.jackson.annotation.JsonIgnore;
import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec;
import tools.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * One resource. {@code problem} says why it cannot be used, and {@code typed} is null exactly then.
 *
 * @param spec  the spec as written
 * @param notes free text below the frontmatter (Markdown kinds only)
 */
public record ResourceDocument(String kind, String id, ResourceMetadata metadata, JsonNode spec, String notes,
                               String revision, Instant updatedAt, String problem, @JsonIgnore ResourceSpec typed) {

    /** The typed spec of a resource without a problem. */
    public <T extends ResourceSpec> T spec(Class<T> type) {
        return type.cast(typed);
    }

    @JsonIgnore
    public boolean usable() {
        return problem == null && metadata.enabled();
    }
}
