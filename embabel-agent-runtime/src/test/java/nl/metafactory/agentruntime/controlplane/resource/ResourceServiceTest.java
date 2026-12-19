package nl.metafactory.agentruntime.controlplane.resource;

import nl.metafactory.agentruntime.controlplane.FakeServer;
import nl.metafactory.agentruntime.controlplane.Workbench;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.GUARDRAIL;
import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.LLM_PROVIDER;
import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.MODEL_PROFILE;
import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class ResourceServiceTest {

    private static final Map<String, Object> OLLAMA = Map.of("type", "OLLAMA");

    @TempDir Path folder;
    private Workbench bench;

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
    }

    private static String code(ThrowingCallable call) {
        return catchThrowableOfType(ControlPlaneException.class, call).code();
    }

    private static ResourceService.Change secret(String source, String value, String revision) {
        return new ResourceService.Change(new ResourceMetadata("key", null, null, null, null, null, true),
                FakeServer.JSON.valueToTree(Map.of("source", source, "key", "OPENAI_API_KEY")), null, revision, value);
    }

    @Test
    void changesOnlyWhatTheUserSaw() {
        var first = bench.put(LLM_PROVIDER, "local", OLLAMA);
        assertThat(code(() -> bench.service.create(LLM_PROVIDER, Workbench.change("local", OLLAMA, null, true, null), "bob")))
                .isEqualTo("RESOURCE_EXISTS");
        bench.put(LLM_PROVIDER, "local", Map.of("type", "OLLAMA", "maxRetries", 2));

        assertThat(code(() -> bench.service.update(LLM_PROVIDER, "local",
                Workbench.change("local", OLLAMA, null, true, first.revision()), "bob"))).isEqualTo("DEFINITION_CHANGED");
        assertThat(code(() -> bench.service.delete(LLM_PROVIDER, "local", first.revision(), "bob")))
                .isEqualTo("DEFINITION_CHANGED");
        String revision = bench.store.get(LLM_PROVIDER, "local").revision();
        assertThat(code(() -> bench.service.update(LLM_PROVIDER, "local",
                Workbench.change("renamed", OLLAMA, null, true, revision), "bob"))).isEqualTo("RESOURCE_INVALID");
        bench.service.delete(LLM_PROVIDER, "local", revision, "bob");

        assertThat(code(() -> bench.store.get(LLM_PROVIDER, "local"))).isEqualTo("NOT_FOUND");
        assertThat(bench.audit.list()).extracting(entry -> entry.principal() + " " + entry.action())
                .containsExactly("bob deleted", "alice updated", "alice created");
    }

    @Test
    void refusesInvalidResources() {
        assertThatThrownBy(() -> bench.put(LLM_PROVIDER, "Not A Slug", OLLAMA)).hasMessageContaining("lowercase");
        assertThatThrownBy(() -> bench.put(LLM_PROVIDER, "p", Map.of())).hasMessageContaining("type is required");
        assertThatThrownBy(() -> bench.service.create(LLM_PROVIDER,
                new ResourceService.Change(null, null, null, null, null), "a")).hasMessageContaining("metadata.name");
        assertThatThrownBy(() -> bench.put(GUARDRAIL, "pii-protection", Map.of("type", "PII", "stages", List.of("INPUT"))))
                .as("a built-in guardrail cannot be replaced").hasMessageContaining("already exists");
        assertThat(folder).isEmptyDirectory();
    }

    @Test
    void keepsWhatIsInUse() {
        bench.agent("http://models");
        var provider = bench.store.get(LLM_PROVIDER, "gateway");
        assertThatThrownBy(() -> bench.service.delete(LLM_PROVIDER, "gateway", provider.revision(), "bob"))
                .hasMessage("model-profiles/large");
        assertThat(code(() -> bench.service.requireFileUnused(false, "helper"))).isEqualTo("RESOURCE_IN_USE");
        assertThat(code(() -> bench.service.requireFileUnused(true, "lookup"))).isEqualTo("RESOURCE_IN_USE");
        bench.service.requireFileUnused(true, "other");

        // the active version still needs what its binding no longer refers to
        var version = bench.versions.create(bench.snapshots.capture("support").snapshot(), null, "alice");
        for (var status : List.of("VALIDATED", "PUBLISHED", "ACTIVE")) {
            bench.versions.move("support", version.version(),
                    nl.metafactory.agentruntime.controlplane.agent.AgentVersions.Status.valueOf(status));
        }
        var binding = bench.store.get(ResourceKind.AGENT_BINDING, "support");
        assertThat(bench.service.users(ResourceKind.AGENT_BINDING, "support")).as("a live agent")
                .containsExactly("active-agent/support");
        bench.put(MODEL_PROFILE, "other", Map.of("role", "agent-chat"));
        bench.bind(Map.of("modelProfileRef", "other"));
        assertThat(binding.revision()).isNotEqualTo(bench.store.get(ResourceKind.AGENT_BINDING, "support").revision());
        assertThat(bench.service.users(MODEL_PROFILE, "large")).containsExactly("active-agent/support");
    }

    @Test
    void storesTheValueOfASecretEncryptedAndApart() throws Exception {
        assertThatThrownBy(() -> bench.service.create(SECRET, secret("STORED", " ", null), "alice"))
                .hasMessage("a stored secret needs a value");
        var created = bench.service.create(SECRET, secret("STORED", "s3cret-value", null), "alice");

        assertThat(bench.secrets.resolve("key")).isEqualTo("s3cret-value");
        assertThat(Files.readString(folder.resolve("secrets/key.yaml"))).doesNotContain("s3cret-value");
        assertThat(bench.db.jdbc.sql("SELECT ciphertext FROM secret_values").query(String.class).single())
                .doesNotContain("s3cret-value");
        assertThat(bench.audit.list().toString()).contains("with a new value").doesNotContain("s3cret-value");
        bench.service.update(SECRET, "key", secret("STORED", null, created.revision()), "alice");
        assertThat(bench.secrets.resolve("key")).as("kept").isEqualTo("s3cret-value");

        bench.service.update(SECRET, "key", secret("ENV", null, bench.store.get(SECRET, "key").revision()), "alice");
        assertThat(bench.vault.has("key")).as("no longer stored").isFalse();
        bench.service.delete(SECRET, "key", bench.store.get(SECRET, "key").revision(), "alice");
        assertThat(bench.store.list(SECRET)).isEmpty();
    }

    @Test
    void neverFollowsLinksAndSaysWhenTheFolderIsReadOnly(@TempDir Path elsewhere) throws Exception {
        bench.file("llm-providers/Not A Slug.yaml", "x");
        bench.file("llm-providers/notes.txt", "x");
        bench.file("llm-providers/huge.yaml", "x".repeat(300_000));
        Files.createSymbolicLink(folder.resolve("llm-providers/linked.yaml"), Files.writeString(elsewhere.resolve("a"), "x"));
        assertThat(bench.store.list(LLM_PROVIDER)).extracting(ResourceDocument::id).startsWith("huge");
        assertThat(bench.store.get(LLM_PROVIDER, "huge").problem()).contains("exceeds");
        assertThat(bench.store.find(LLM_PROVIDER, "../x")).isEmpty();

        bench.put(MODEL_PROFILE, "p", Map.of("role", "agent-chat"));
        var directory = folder.resolve("model-profiles").toFile();
        directory.setWritable(false);
        try {
            assertThat(code(() -> bench.put(MODEL_PROFILE, "p", Map.of("role", "other")))).isEqualTo("DEFINITIONS_READ_ONLY");
            assertThat(code(() -> bench.service.delete(MODEL_PROFILE, "p", bench.store.get(MODEL_PROFILE, "p").revision(), "a")))
                    .isEqualTo("DEFINITIONS_READ_ONLY");
        } finally {
            directory.setWritable(true);
        }
    }

    @Test
    void aFailingDiskIsNotHidden() throws Exception {
        Files.writeString(folder.resolve("guardrails"), "a file");
        Files.createDirectories(folder.resolve("policies/p.md/inside"));

        assertThatThrownBy(() -> bench.store.list(GUARDRAIL)).isInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> nl.metafactory.agentruntime.definitionfiles.AtomicFiles.write(folder.resolve("guardrails/a.md"), "x"))
                .isInstanceOf(UncheckedIOException.class);
        assertThatThrownBy(() -> bench.store.delete(ResourceKind.POLICY, "p")).isInstanceOf(UncheckedIOException.class);
    }
}
