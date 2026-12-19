package nl.metafactory.agentruntime.controlplane.resource;

import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;
import nl.metafactory.common.agentdefinition.MarkdownFrontmatter;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

import java.time.Instant;

/**
 * Reads and writes resource files: {@code apiVersion}, {@code kind}, {@code metadata} and {@code spec}. A Markdown file
 * may also have just {@code name} and {@code description} in its frontmatter; it is listed, but unusable without a spec.
 */
public final class ResourceCodec {

    public static final String API_VERSION = "openjcockpit.io/v1alpha1";

    private final YAMLMapper yaml = YAMLMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
            .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
            .build();

    public ResourceDocument read(ResourceKind kind, String id, String content, Instant updatedAt) {
        String revision = MarkdownFrontmatter.sha256(content);
        String notes = null;
        JsonNode document;
        try {
            String source = content;
            if (kind.markdown()) {
                var split = MarkdownFrontmatter.split(content);
                source = split.yaml();
                notes = split.body().strip();
            }
            document = yaml.readTree(source);
        } catch (JacksonException e) {
            return new ResourceDocument(kind.directory(), id, bare(id), null, notes, revision, updatedAt,
                    "the file is not valid YAML", null);
        } catch (InvalidDefinitionException e) {
            return new ResourceDocument(kind.directory(), id, bare(id), null, null, revision, updatedAt,
                    e.getMessage(), null);
        }
        JsonNode spec = document.get("spec");
        ResourceMetadata metadata = bare(id);
        try {
            metadata = metadata(document, id);
            if (document.has("kind") && !kind.documentKind().equals(document.get("kind").asString())) {
                throw new InvalidDefinitionException("kind must be " + kind.documentKind());
            }
            return new ResourceDocument(kind.directory(), id, metadata, spec, notes, revision, updatedAt, null,
                    typed(kind, spec));
        } catch (InvalidDefinitionException e) {
            return new ResourceDocument(kind.directory(), id, metadata, spec, notes, revision, updatedAt,
                    e.getMessage(), null);
        }
    }

    /** The typed, validated spec. */
    public ResourceSpec typed(ResourceKind kind, JsonNode spec) {
        if (spec == null || !spec.isObject()) {
            throw new InvalidDefinitionException("it has no settings (spec) yet");
        }
        try {
            ResourceSpec typed = yaml.treeToValue(spec, kind.specType());
            typed.validate();
            return typed;
        } catch (JacksonException e) {
            throw new InvalidDefinitionException("spec is not valid: " + e.getOriginalMessage().lines().findFirst().orElse(""));
        }
    }

    public String write(ResourceKind kind, ResourceMetadata metadata, JsonNode spec, String notes) {
        ObjectNode document = yaml.createObjectNode();
        document.put("apiVersion", API_VERSION);
        document.put("kind", kind.documentKind());
        document.set("metadata", withoutEmpty(yaml.valueToTree(metadata)));
        document.set("spec", withoutEmpty((ObjectNode) spec));
        String text = yaml.writeValueAsString(document);
        return kind.markdown() ? "---\n" + text + "---\n" + (notes == null ? "" : notes.strip() + "\n") : text;
    }

    private static ObjectNode withoutEmpty(ObjectNode node) {
        var copy = node.deepCopy();
        copy.properties().removeIf(entry -> entry.getValue().isNull()
                || entry.getValue().isContainer() && entry.getValue().isEmpty()
                || entry.getValue().isString() && entry.getValue().asString().isBlank());
        return copy;
    }

    private ResourceMetadata metadata(JsonNode document, String id) {
        if (!document.has("metadata")) {
            return new ResourceMetadata(id, text(document, "name"), text(document, "description"), null, null, null, true);
        }
        var metadata = (document.get("metadata") instanceof ObjectNode node ? node : yaml.createObjectNode()).deepCopy();
        if (!metadata.has("enabled")) {
            metadata.put("enabled", true);
        }
        if (!id.equals(text(metadata, "name"))) {
            throw new InvalidDefinitionException("metadata.name must be equal to the file name (" + id + ")");
        }
        try {
            return yaml.treeToValue(metadata, ResourceMetadata.class);
        } catch (JacksonException e) {
            throw new InvalidDefinitionException("metadata is not valid: "
                    + e.getOriginalMessage().lines().findFirst().orElse(""));
        }
    }

    private static ResourceMetadata bare(String id) {
        return new ResourceMetadata(id, null, null, null, null, null, true);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
    }
}
