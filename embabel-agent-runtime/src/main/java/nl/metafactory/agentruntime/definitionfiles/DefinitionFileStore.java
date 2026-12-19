package nl.metafactory.agentruntime.definitionfiles;

import nl.metafactory.agentruntime.definition.skill.SkillMarkdownParser;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;
import nl.metafactory.common.agentdefinition.ConfinedRoot;
import nl.metafactory.common.agentdefinition.Identifiers;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;
import nl.metafactory.common.agentdefinition.MarkdownFrontmatter;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Reads and writes the definition files below the root the runtime loads its agents and skills from
 * ({@code AGENT_DEFINITIONS_LOCAL_ROOT}). Agents and skills are only written when the runtime can load them.
 */
public class DefinitionFileStore {

    private record Summary(String name, String description) {
    }

    @FunctionalInterface
    private interface FileAction<T> {
        T run() throws IOException;
    }

    private final ConfinedRoot root;
    private final AgentMarkdownParser agents;
    private final SkillMarkdownParser skills;
    private final YAMLMapper yaml = YAMLMapper.builder().build();

    public DefinitionFileStore(ConfinedRoot root, AgentMarkdownParser agents, SkillMarkdownParser skills) {
        this.root = root;
        this.agents = agents;
        this.skills = skills;
    }

    /** False when the files are mounted read-only or owned by another user. */
    public boolean writable() {
        return Files.isWritable(root.path()) && Stream.of(DefinitionKind.values())
                .map(kind -> root.path().resolve(kind.directory()))
                .allMatch(directory -> Files.notExists(directory) || Files.isWritable(directory));
    }

    public List<DefinitionFile> list(DefinitionKind kind) {
        Optional<Path> directory = root.resolve(kind.directory());
        if (directory.isEmpty()) {
            return List.of();
        }
        return io(() -> {
            try (Stream<Path> entries = Files.list(directory.get())) {
                return entries.map(entry -> idOf(kind, entry)).flatMap(Optional::stream).sorted()
                        .map(id -> read(kind, id)).flatMap(Optional::stream)
                        .map(DefinitionFile::withoutContent).toList();
            }
        });
    }

    public DefinitionFile get(DefinitionKind kind, String id) {
        return read(kind, id).orElseThrow(() -> new DefinitionFileException(HttpStatus.NOT_FOUND,
                "DEFINITION_NOT_FOUND", "There is no " + kind.directory() + " file with id " + id));
    }

    public synchronized DefinitionFile create(DefinitionKind kind, String id, String content) {
        validate(kind, id, content);
        if (exists(kind, id)) {
            throw new DefinitionFileException(HttpStatus.CONFLICT, "DEFINITION_EXISTS",
                    "A " + kind.directory() + " file with id " + id + " already exists");
        }
        return write(kind, id, content);
    }

    public synchronized DefinitionFile update(DefinitionKind kind, String id, String content, String revision) {
        requireRevision(get(kind, id), revision);
        validate(kind, id, content);
        return write(kind, id, content);
    }

    /** Deletes the file; for a skill its whole folder. */
    public synchronized void delete(DefinitionKind kind, String id, String revision) {
        requireRevision(get(kind, id), revision);
        requireWritable();
        Path file = path(kind, id);
        Path target = kind == DefinitionKind.SKILLS ? file.getParent() : file;
        io(() -> {
            try (Stream<Path> tree = Files.walk(target)) {
                // children before their directory; a symlink is deleted, never followed
                for (Path path : tree.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
            return null;
        });
    }

    private Optional<DefinitionFile> read(DefinitionKind kind, String id) {
        requireId(id);
        Optional<Path> file;
        String content;
        try {
            file = root.resolve(kind.segments(id).toArray(String[]::new));
            if (file.isEmpty()) {
                return Optional.empty();
            }
            content = ConfinedRoot.readBounded(file.get());
        } catch (InvalidDefinitionException e) {
            return Optional.of(new DefinitionFile(kind.directory(), id, null, null, null, null, e.getMessage(), List.of()));
        }
        Summary summary = new Summary(null, null);
        String problem = null;
        try {
            summary = parse(kind, id, content);
        } catch (InvalidDefinitionException e) {
            problem = e.getMessage();
        }
        return Optional.of(new DefinitionFile(kind.directory(), id, summary.name(), summary.description(), content,
                MarkdownFrontmatter.sha256(content), problem, otherFiles(kind, file.get())));
    }

    private List<String> otherFiles(DefinitionKind kind, Path file) {
        if (kind != DefinitionKind.SKILLS) {
            return List.of();
        }
        Path folder = file.getParent();
        return io(() -> {
            try (Stream<Path> tree = Files.walk(folder)) {
                return tree.filter(path -> !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !path.equals(file))
                        .map(path -> folder.relativize(path).toString()).sorted().toList();
            }
        });
    }

    private Optional<String> idOf(DefinitionKind kind, Path entry) {
        String name = entry.getFileName().toString();
        if (kind == DefinitionKind.SKILLS) {
            return Optional.of(name).filter(id -> Identifiers.isSlug(id) && !Files.isSymbolicLink(entry));
        }
        return Optional.of(name).filter(file -> file.endsWith(".md") && !Files.isSymbolicLink(entry))
                .map(file -> file.substring(0, file.length() - ".md".length())).filter(Identifiers::isSlug);
    }

    private void validate(DefinitionKind kind, String id, String content) {
        requireId(id);
        try {
            parse(kind, id, content);
        } catch (InvalidDefinitionException e) {
            throw invalid(e.getMessage());
        }
    }

    /** The name and description of valid content; agents and skills go through the parsers the runtime loads them with. */
    private Summary parse(DefinitionKind kind, String id, String content) {
        var split = MarkdownFrontmatter.split(content);
        if (kind == DefinitionKind.AGENTS && !agents.parse(content).id().equals(id)) {
            throw new InvalidDefinitionException("id must be equal to the file name (" + id + ")");
        }
        if (kind == DefinitionKind.SKILLS) {
            skills.parse(content, id);
        }
        // valid YAML: the parser above read it
        JsonNode frontmatter = yaml.readTree(split.yaml());
        String name = text(frontmatter, "name");
        return new Summary(name == null ? id : name, text(frontmatter, "description"));
    }

    private static String text(JsonNode frontmatter, String field) {
        JsonNode value = frontmatter.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString().strip() : null;
    }

    private boolean exists(DefinitionKind kind, String id) {
        // a skill folder without SKILL.md counts too: its files must not end up in the new skill
        return Files.exists(kind == DefinitionKind.SKILLS ? path(kind, id).getParent() : path(kind, id),
                LinkOption.NOFOLLOW_LINKS);
    }

    private Path path(DefinitionKind kind, String id) {
        return root.path().resolve(String.join("/", kind.segments(id)));
    }

    private DefinitionFile write(DefinitionKind kind, String id, String content) {
        requireWritable();
        // rejects a symlinked directory or file
        root.resolve(kind.segments(id).toArray(String[]::new));
        Path file = path(kind, id);
        AtomicFiles.write(file, content);
        return get(kind, id);
    }

    private void requireWritable() {
        if (!writable()) {
            throw new DefinitionFileException(HttpStatus.CONFLICT, "DEFINITIONS_READ_ONLY",
                    "The definition files of this runtime are read-only");
        }
    }

    private static void requireRevision(DefinitionFile current, String revision) {
        // null: unreadable content, which nobody can have seen
        if (current.revision() != null && !current.revision().equals(revision)) {
            throw new DefinitionFileException(HttpStatus.CONFLICT, "DEFINITION_CHANGED",
                    "The file was changed since it was opened");
        }
    }

    private static void requireId(String id) {
        if (!Identifiers.isSlug(id)) {
            throw invalid("id must be lowercase words joined by hyphens (max " + Identifiers.MAX_LENGTH + " characters)");
        }
    }

    private static DefinitionFileException invalid(String message) {
        return new DefinitionFileException(HttpStatus.BAD_REQUEST, "DEFINITION_INVALID", message);
    }

    private static <T> T io(FileAction<T> action) {
        try {
            return action.run();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
