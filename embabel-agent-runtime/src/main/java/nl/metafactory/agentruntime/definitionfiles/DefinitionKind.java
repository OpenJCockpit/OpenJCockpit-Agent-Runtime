package nl.metafactory.agentruntime.definitionfiles;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The Markdown definitions below the definition root. Everything else there is a resource of the control plane. */
public enum DefinitionKind {

    AGENTS("agents"),
    SKILLS("skills");

    static final String SKILL_FILE = "SKILL.md";

    private final String directory;

    DefinitionKind(String directory) {
        this.directory = directory;
    }

    /** Directory below the definition root, and the kind's name in the API. */
    public String directory() {
        return directory;
    }

    public static Optional<DefinitionKind> of(String directory) {
        return Arrays.stream(values()).filter(kind -> kind.directory.equals(directory)).findFirst();
    }

    /** Path segments of one definition; a skill is a folder that may hold more files than its SKILL.md. */
    List<String> segments(String id) {
        return this == SKILLS ? List.of(directory, id, SKILL_FILE) : List.of(directory, id + ".md");
    }
}
