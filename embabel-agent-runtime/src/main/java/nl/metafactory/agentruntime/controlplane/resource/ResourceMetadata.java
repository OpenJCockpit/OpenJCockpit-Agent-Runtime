package nl.metafactory.agentruntime.controlplane.resource;

import java.util.List;
import java.util.Map;

/** {@code tenants}: who may use the resource; empty means every tenant, except for agent bindings (nobody). */
public record ResourceMetadata(String name, String displayName, String description, String version,
                               Map<String, String> labels, List<String> tenants, boolean enabled) {

    public ResourceMetadata {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        tenants = tenants == null ? List.of() : List.copyOf(tenants);
    }

    public boolean availableTo(String tenant) {
        return tenants.isEmpty() || tenants.contains(tenant);
    }
}
