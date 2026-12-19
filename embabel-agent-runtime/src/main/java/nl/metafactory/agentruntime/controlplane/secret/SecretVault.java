package nl.metafactory.agentruntime.controlplane.secret;

import nl.metafactory.agentruntime.controlplane.resource.ControlPlaneException;
import org.springframework.jdbc.core.simple.JdbcClient;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;

/** Stored secret values: AES-256-GCM, bound to their id so one row cannot stand in for another. */
public class SecretVault {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final SecretKeySpec key;
    private final Clock clock;

    public SecretVault(JdbcClient jdbc, String base64Key, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.key = base64Key == null || base64Key.isBlank() ? null : key(base64Key.strip());
    }

    private static SecretKeySpec key(String base64) {
        byte[] bytes = Base64.getDecoder().decode(base64);
        if (bytes.length != 32) {
            throw new IllegalArgumentException("openjcockpit.secrets.key must be base64 of 32 bytes");
        }
        return new SecretKeySpec(bytes, "AES");
    }

    public boolean available() {
        return key != null;
    }

    public boolean has(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM secret_values WHERE id = ?").param(id).query(Integer.class).single() > 0;
    }

    public void store(String id, String value) {
        requireAvailable();
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        String ciphertext = Base64.getEncoder().encodeToString(
                crypt(Cipher.ENCRYPT_MODE, id, nonce, value.getBytes(StandardCharsets.UTF_8)));
        delete(id);
        jdbc.sql("INSERT INTO secret_values (id, nonce, ciphertext, updated_at) VALUES (?, ?, ?, ?)")
                .params(id, Base64.getEncoder().encodeToString(nonce), ciphertext, Timestamp.from(clock.instant())).update();
    }

    public Optional<String> read(String id) {
        requireAvailable();
        return jdbc.sql("SELECT nonce, ciphertext FROM secret_values WHERE id = ?").param(id)
                .query((row, i) -> new String(crypt(Cipher.DECRYPT_MODE, id, Base64.getDecoder().decode(row.getString(1)),
                        Base64.getDecoder().decode(row.getString(2))), StandardCharsets.UTF_8)).optional();
    }

    public void delete(String id) {
        jdbc.sql("DELETE FROM secret_values WHERE id = ?").param(id).update();
    }

    private void requireAvailable() {
        if (key == null) {
            throw ControlPlaneException.conflict("SECRET_STORE_UNAVAILABLE",
                    "This runtime has no OPENJCOCKPIT_SECRETS_KEY, so it cannot store secrets");
        }
    }

    private byte[] crypt(int mode, String id, byte[] nonce, byte[] input) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("secret " + id + " cannot be processed with the configured key", e);
        }
    }
}
