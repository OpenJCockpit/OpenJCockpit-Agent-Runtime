package nl.metafactory.agentruntime.controlplane.resource;

import nl.metafactory.agentruntime.definitionfiles.AtomicFiles;
import nl.metafactory.common.agentdefinition.ConfinedRoot;
import nl.metafactory.common.agentdefinition.Identifiers;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** The resource files below the definition root. A file edited by hand is picked up at the next read. */
public class ResourceStore {

    private final ConfinedRoot root;
    private final ResourceCodec codec;

    public ResourceStore(ConfinedRoot root, ResourceCodec codec) {
        this.root = root;
        this.codec = codec;
    }

    public List<ResourceDocument> list(ResourceKind kind) {
        Optional<Path> directory = root.resolve(kind.directory());
        if (directory.isEmpty()) {
            return List.of();
        }
        String suffix = kind.fileName("");
        try (Stream<Path> files = Files.list(directory.get())) {
            return files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(suffix))
                    .map(name -> name.substring(0, name.length() - suffix.length())).filter(Identifiers::isSlug)
                    .sorted().map(id -> find(kind, id)).flatMap(Optional::stream).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Optional<ResourceDocument> find(ResourceKind kind, String id) {
        if (!Identifiers.isSlug(id)) {
            return Optional.empty();
        }
        try {
            Optional<Path> file = root.resolve(kind.directory(), kind.fileName(id));
            if (file.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(codec.read(kind, id, ConfinedRoot.readBounded(file.get()),
                    Instant.ofEpochMilli(file.get().toFile().lastModified())));
        } catch (InvalidDefinitionException e) {
            // a symlink or an oversized file
            return Optional.of(new ResourceDocument(kind.directory(), id,
                    new ResourceMetadata(id, null, null, null, null, null, true), null, null, null, null,
                    e.getMessage(), null));
        }
    }

    public ResourceDocument get(ResourceKind kind, String id) {
        return find(kind, id).orElseThrow(() -> ControlPlaneException.notFound(kind.documentKind() + " " + id));
    }

    ResourceDocument write(ResourceKind kind, ResourceMetadata metadata, JsonNode spec, String notes) {
        requireWritable(kind);
        // rejects a symlinked directory or file
        root.resolve(kind.directory(), kind.fileName(metadata.name()));
        AtomicFiles.write(path(kind, metadata.name()), codec.write(kind, metadata, spec, notes));
        return get(kind, metadata.name());
    }

    void delete(ResourceKind kind, String id) {
        requireWritable(kind);
        try {
            Files.deleteIfExists(path(kind, id));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void requireWritable(ResourceKind kind) {
        Path directory = root.path().resolve(kind.directory());
        if (!Files.isWritable(Files.exists(directory, LinkOption.NOFOLLOW_LINKS) ? directory : root.path())) {
            throw ControlPlaneException.conflict("DEFINITIONS_READ_ONLY",
                    "The definition files of this runtime are read-only");
        }
    }

    private Path path(ResourceKind kind, String id) {
        return root.path().resolve(kind.directory()).resolve(kind.fileName(id));
    }
}
