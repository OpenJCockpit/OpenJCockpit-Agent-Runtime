package nl.metafactory.agentruntime.definitionfiles;

import nl.metafactory.agentruntime.definition.skill.SkillMarkdownParser;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;
import nl.metafactory.common.agentdefinition.ConfinedRoot;
import nl.metafactory.common.agentdefinition.InvalidDefinitionException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static nl.metafactory.agentruntime.definitionfiles.DefinitionKind.AGENTS;
import static nl.metafactory.agentruntime.definitionfiles.DefinitionKind.SKILLS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class DefinitionFileStoreTest {

    static final String AGENT = """
            ---
            id: triage
            name: Triage
            version: "1"
            description: Sorts work
            model: agent-chat
            ---
            Sort the work.
            """;
    static final String SKILL = """
            ---
            name: lookup
            description: Looks things up
            ---
            Look it up.
            """;
    @TempDir Path root;
    private DefinitionFileStore store;

    @BeforeEach
    void setUp() {
        store = new DefinitionFileStore(new ConfinedRoot(root), new AgentMarkdownParser(), new SkillMarkdownParser());
    }

    @AfterEach
    void makeDeletable() {
        root.toFile().setWritable(true);
    }

    private static String code(ThrowingCallable call) {
        return catchThrowableOfType(DefinitionFileException.class, call).code();
    }

    @Test
    void createsTheFileTheRuntimeLoadsAndListsItWithoutContent() throws Exception {
        assertThat(store.list(AGENTS)).isEmpty();

        var created = store.create(AGENTS, "triage", AGENT);

        assertThat(Files.readString(root.resolve("agents/triage.md"))).isEqualTo(AGENT);
        assertThat(created.name()).isEqualTo("Triage");
        assertThat(created.content()).isEqualTo(AGENT);
        assertThat(created.problem()).isNull();
        assertThat(store.list(AGENTS)).singleElement().satisfies(file -> {
            assertThat(file.description()).isEqualTo("Sorts work");
            assertThat(file.content()).isNull();
            assertThat(file.revision()).isEqualTo(created.revision());
        });
        // no temporary file is left behind
        try (var files = Files.list(root.resolve("agents"))) {
            assertThat(files).hasSize(1);
        }
        assertThat(code(() -> store.create(AGENTS, "triage", AGENT))).isEqualTo("DEFINITION_EXISTS");
    }

    @Test
    void updatesOnlyTheRevisionTheUserSaw() {
        var first = store.create(AGENTS, "triage", AGENT);
        var second = store.update(AGENTS, "triage", AGENT + "Ever.\n", first.revision());

        assertThat(second.revision()).isNotEqualTo(first.revision());
        assertThat(code(() -> store.update(AGENTS, "triage", AGENT, first.revision()))).isEqualTo("DEFINITION_CHANGED");
        assertThat(code(() -> store.delete(AGENTS, "triage", null))).isEqualTo("DEFINITION_CHANGED");
        assertThat(store.get(AGENTS, "triage").content()).endsWith("Ever.\n");
    }

    @Test
    void deletesASkillWithItsWholeFolder() throws Exception {
        store.create(SKILLS, "lookup", SKILL);
        Files.createDirectories(root.resolve("skills/lookup/references"));
        Files.writeString(root.resolve("skills/lookup/references/codes.md"), "codes");
        Path outside = Files.writeString(root.resolve("outside.md"), "keep");
        Files.createSymbolicLink(root.resolve("skills/lookup/link.md"), outside);

        var skill = store.get(SKILLS, "lookup");
        assertThat(skill.files()).containsExactly("link.md", "references/codes.md");
        store.delete(SKILLS, "lookup", skill.revision());

        assertThat(root.resolve("skills/lookup")).doesNotExist();
        assertThat(outside).exists();
        assertThat(code(() -> store.get(SKILLS, "lookup"))).isEqualTo("DEFINITION_NOT_FOUND");
    }

    @Test
    void deletesOneAgentFile() {
        var kept = store.create(AGENTS, "triage", AGENT);
        var removed = store.create(AGENTS, "other", AGENT.replace("id: triage", "id: other"));
        store.delete(AGENTS, "other", removed.revision());

        assertThat(store.list(AGENTS)).extracting(DefinitionFile::id).containsExactly(kept.id());
    }

    @Test
    void refusesWhatTheRuntimeCannotLoad() {
        assertThatThrownBy(() -> store.create(AGENTS, "other", AGENT)).hasMessageContaining("equal to the file name");
        assertThatThrownBy(() -> store.create(AGENTS, "triage", AGENT.replace("model: agent-chat\n", "")))
                .hasMessageContaining("model is required");
        assertThatThrownBy(() -> store.create(SKILLS, "other", SKILL)).isInstanceOf(DefinitionFileException.class);
        assertThatThrownBy(() -> store.create(SKILLS, "p", "no frontmatter")).hasMessageContaining("frontmatter");
        assertThat(code(() -> store.create(AGENTS, "../p", AGENT))).isEqualTo("DEFINITION_INVALID");
        assertThat(code(() -> store.get(AGENTS, null))).isEqualTo("DEFINITION_INVALID");
        assertThat(root).isEmptyDirectory();
    }

    @Test
    void showsBrokenFilesWithTheirProblemSoTheyCanBeFixed() throws Exception {
        Files.createDirectories(root.resolve("agents"));
        Files.writeString(root.resolve("agents/broken.md"), "no frontmatter");
        Files.writeString(root.resolve("agents/nameless.md"), AGENT.replace("id: triage\nname: Triage", "id: nameless"));
        Files.writeString(root.resolve("agents/huge.md"), "x".repeat(300_000));
        Files.writeString(root.resolve("agents/Not A Slug.md"), AGENT);
        Files.writeString(root.resolve("agents/notes.txt"), "ignored");
        Files.createSymbolicLink(root.resolve("agents/linked.md"), root.resolve("agents/broken.md"));
        Files.createDirectories(root.resolve("skills/empty"));
        Files.createDirectories(root.resolve("skills/linked"));
        Files.createSymbolicLink(root.resolve("skills/linked/SKILL.md"), root.resolve("agents/broken.md"));

        assertThat(store.list(AGENTS)).extracting(DefinitionFile::id).containsExactly("broken", "huge", "nameless");
        assertThat(store.list(SKILLS)).extracting(DefinitionFile::id).containsExactly("linked");
        assertThat(store.get(AGENTS, "nameless").name()).isEqualTo("nameless");
        assertThat(store.get(AGENTS, "huge").problem()).contains("exceeds");
        var broken = store.get(AGENTS, "broken");
        assertThat(broken.problem()).contains("frontmatter");
        assertThat(store.update(AGENTS, "broken", AGENT.replace("triage", "broken"), broken.revision()).problem()).isNull();
        // a folder that has no SKILL.md still holds files that are not the new skill's
        assertThat(code(() -> store.create(SKILLS, "empty", SKILL.replace("lookup", "empty")))).isEqualTo("DEFINITION_EXISTS");
    }

    @Test
    void neverFollowsASymlinkedFolder(@TempDir Path elsewhere) throws Exception {
        Files.createSymbolicLink(root.resolve("agents"), elsewhere);

        assertThatThrownBy(() -> store.create(AGENTS, "triage", AGENT)).isInstanceOf(InvalidDefinitionException.class);
        assertThat(elsewhere).isEmptyDirectory();
    }

    @Test
    void aReadOnlyMountRefusesChanges() {
        assertThat(store.writable()).isTrue();
        var file = store.create(AGENTS, "triage", AGENT);
        root.toFile().setWritable(false);

        assertThat(store.writable()).isFalse();
        assertThat(code(() -> store.update(AGENTS, "triage", AGENT, file.revision()))).isEqualTo("DEFINITIONS_READ_ONLY");
        assertThat(code(() -> store.delete(AGENTS, "triage", file.revision()))).isEqualTo("DEFINITIONS_READ_ONLY");
    }

    @Test
    void aFailingDiskIsNotHidden() throws Exception {
        Files.writeString(root.resolve("agents"), "a file, not a folder");

        assertThatThrownBy(() -> store.list(AGENTS)).isInstanceOf(UncheckedIOException.class);
    }
}
