package nl.metafactory.agentruntime.controlplane.secret;

import nl.metafactory.agentruntime.controlplane.Workbench;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretResolverTest {

    @TempDir Path folder;
    private Workbench bench;

    @BeforeEach
    void setUp() {
        bench = new Workbench(folder);
    }

    private void secret(String source, String key) {
        bench.put(ResourceKind.SECRET, "key", Map.of("source", source, "key", key));
    }

    @Test
    void readsOnlyTheEnvironmentVariablesItMay() {
        bench.environment.putAll(Map.of("OPENAI_API_KEY", " sk-1 ", "RUNTIME_SECRET_GIT", "git-1", "DB_PASSWORD", "db"));
        secret("ENV", "OPENAI_API_KEY");
        assertThat(bench.secrets.resolve("key")).isEqualTo("sk-1");
        secret("ENV", "RUNTIME_SECRET_GIT");
        assertThat(bench.secrets.resolve("key")).isEqualTo("git-1");
        secret("ENV", "DB_PASSWORD");
        assertThatThrownBy(() -> bench.secrets.resolve("key")).hasMessageContaining("OPENJCOCKPIT_SECRETS_ENV_NAMES")
                .hasMessageNotContaining("db-");
        assertThat(bench.secrets.available("key")).isFalse();
        secret("ENV", "RUNTIME_SECRET_MISSING");
        assertThatThrownBy(() -> bench.secrets.resolve("key")).hasMessage("secret key has no value");
    }

    @Test
    void readsMountedFiles() {
        secret("FILE", "token");
        assertThat(bench.secrets.available("key")).as("no folder").isFalse();
        bench.file("mounted/token", "from-file\n");
        assertThat(bench.secrets.resolve("key")).isEqualTo("from-file");
        assertThat(bench.secrets.available("key")).isTrue();
    }

    @Test
    void aMissingOrDisabledSecretHasNoValue() {
        assertThat(bench.secrets.resolve(null)).isNull();
        assertThat(bench.secrets.resolve(" ")).isNull();
        assertThatThrownBy(() -> bench.secrets.resolve("other")).hasMessageContaining("missing, invalid or disabled");
        bench.put(ResourceKind.SECRET, "key", Map.of("source", "ENV", "key", "OPENAI_API_KEY"), List.of(), false);
        assertThatThrownBy(() -> bench.secrets.resolve("key")).hasMessageContaining("disabled");
    }

    @Test
    void aValueCannotBeReadWithAnotherKeyOrUnderAnotherName() {
        bench.vault.store("key", "value");
        var other = new SecretVault(bench.db.jdbc, Base64.getEncoder().encodeToString("x".repeat(32).getBytes()), Clock.systemUTC());
        assertThatThrownBy(() -> other.read("key")).isInstanceOf(IllegalStateException.class);
        bench.db.jdbc.sql("UPDATE secret_values SET id = 'stolen'").update();
        assertThatThrownBy(() -> bench.vault.read("stolen")).isInstanceOf(IllegalStateException.class);

        var without = new SecretVault(bench.db.jdbc, " ", Clock.systemUTC());
        assertThat(without.available()).isFalse();
        assertThat(new SecretVault(bench.db.jdbc, null, Clock.systemUTC()).available()).isFalse();
        assertThatThrownBy(() -> without.store("key", "v")).hasMessageContaining("OPENJCOCKPIT_SECRETS_KEY");
        assertThatThrownBy(() -> new SecretVault(bench.db.jdbc, "c2hvcnQ=", Clock.systemUTC()))
                .hasMessageContaining("32 bytes");
        assertThat(new SecretProperties(null, null, null).envNames()).isEmpty();
    }
}
