package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.resource.ResourceDocument;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceMetadata;
import nl.metafactory.agentruntime.definition.skill.SkillPackage;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Optional;

/** A binding and everything it refers to, as it was when the version was made. Secrets are only named. */
public record AgentSnapshot(Item binding, String agentMarkdown, List<SkillPackage> skills, List<Item> resources) {

    public record Item(String kind, String id, ResourceMetadata metadata, JsonNode spec) {

        static Item of(ResourceDocument document) {
            return new Item(document.kind(), document.id(), document.metadata(), document.spec());
        }

        boolean is(ResourceKind other) {
            return kind.equals(other.directory());
        }
    }

    public AgentSnapshot {
        skills = List.copyOf(skills);
        resources = List.copyOf(resources);
    }

    Optional<Item> find(ResourceKind kind, String id) {
        return resources.stream().filter(item -> item.is(kind) && item.id().equals(id)).findFirst();
    }

    List<Item> all(ResourceKind kind) {
        return resources.stream().filter(item -> item.is(kind)).toList();
    }
}
