package nl.metafactory.agentruntime.controlplane.resource;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static nl.metafactory.agentruntime.controlplane.FakeServer.JSON;
import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.MODEL_PROFILE;
import static nl.metafactory.agentruntime.controlplane.resource.ResourceKind.POLICY;
import static org.assertj.core.api.Assertions.assertThat;

class ResourceCodecTest {

    private final ResourceCodec codec = new ResourceCodec();

    private ResourceDocument read(ResourceKind kind, String content) {
        return codec.read(kind, "one", content, Instant.EPOCH);
    }

    @Test
    void readsBackWhatItWrites() {
        var metadata = new ResourceMetadata("one", "One", "The first", "2", Map.of("team", "a"), List.of("acme"), false);
        var rules = JSON.valueToTree(Map.of("rules", List.of(Map.of("tools", List.of("*"), "effect", "DENY")),
                "unset", List.of()));

        String file = codec.write(POLICY, metadata, rules, " Never. ");
        var read = read(POLICY, file);

        assertThat(file).startsWith("---\napiVersion: openjcockpit.io/v1alpha1\nkind: Policy\n").endsWith("---\nNever.\n")
                .doesNotContain("unset");
        assertThat(read.problem()).isNull();
        assertThat(read.metadata()).isEqualTo(metadata);
        assertThat(read.notes()).isEqualTo("Never.");
        assertThat(read.usable()).as("disabled").isFalse();
        assertThat(read(MODEL_PROFILE, codec.write(MODEL_PROFILE, metadata, JSON.valueToTree(Map.of("role", "r")), null))
                .problem()).isNull();
        assertThat(codec.write(POLICY, metadata, rules, null)).endsWith("---\n");
    }

    @Test
    void aFileFromBeforeThereWereSettingsIsListedButUnusable() {
        var old = read(POLICY, "---\nname: No deletes\ndescription: Never delete data\n---\nText");

        assertThat(old.metadata().displayName()).isEqualTo("No deletes");
        assertThat(old.metadata().description()).isEqualTo("Never delete data");
        assertThat(old.problem()).isEqualTo("it has no settings (spec) yet");
        assertThat(old.usable()).isFalse();
    }

    @Test
    void saysWhatIsWrongWithAFile() {
        assertThat(read(MODEL_PROFILE, "a: [1").problem()).isEqualTo("the file is not valid YAML");
        assertThat(read(POLICY, "no frontmatter").problem()).contains("frontmatter");
        assertThat(read(MODEL_PROFILE, "kind: Policy\nspec: {role: r}").problem()).isEqualTo("kind must be ModelProfile");
        assertThat(read(MODEL_PROFILE, "metadata: {name: two}\nspec: {role: r}").problem()).contains("equal to the file name");
        assertThat(read(MODEL_PROFILE, "metadata: text").problem()).contains("equal to the file name");
        assertThat(read(MODEL_PROFILE, "metadata: {name: one, enabled: {}}").problem()).startsWith("metadata is not valid");
        assertThat(read(MODEL_PROFILE, "metadata: {name: one}\nspec: {role: r}").usable()).isTrue();
    }
}
