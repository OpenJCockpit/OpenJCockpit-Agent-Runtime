package nl.metafactory.agentruntime.controlplane.secret;

import nl.metafactory.agentruntime.controlplane.resource.ResourceDocument;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.controlplane.spec.SecretSpec;
import nl.metafactory.common.agentdefinition.ConfinedRoot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.UnaryOperator;

/** Turns a secret's name into its value, at the moment it is needed. */
public class SecretResolver {

    /** No value for a secret. The message names the secret and never contains a value. */
    public static final class SecretUnavailableException extends RuntimeException {
        SecretUnavailableException(String message) {
            super(message);
        }
    }

    private final ResourceStore resources;
    private final SecretVault vault;
    private final SecretProperties properties;
    private final UnaryOperator<String> environment;

    public SecretResolver(ResourceStore resources, SecretVault vault, SecretProperties properties,
                          UnaryOperator<String> environment) {
        this.resources = resources;
        this.vault = vault;
        this.properties = properties;
        this.environment = environment;
    }

    /** Null when no secret is referred to. */
    public String resolve(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        var document = resources.find(ResourceKind.SECRET, id).filter(ResourceDocument::usable)
                .orElseThrow(() -> new SecretUnavailableException("secret " + id + " is missing, invalid or disabled"));
        return value(id, document.spec(SecretSpec.class)).map(String::strip).filter(value -> !value.isEmpty())
                .orElseThrow(() -> new SecretUnavailableException("secret " + id + " has no value"));
    }

    /** Whether a value can be found, without giving it. */
    public boolean available(String id) {
        try {
            return resolve(id) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Optional<String> value(String id, SecretSpec secret) {
        return switch (secret.source()) {
            case STORED -> vault.read(id);
            case ENV -> {
                if (!properties.allowsEnv(secret.key())) {
                    throw new SecretUnavailableException("secret " + id + " refers to environment variable "
                            + secret.key() + ", which is not in OPENJCOCKPIT_SECRETS_ENV_NAMES");
                }
                yield Optional.ofNullable(environment.apply(secret.key()));
            }
            case FILE -> {
                Path directory = Path.of(properties.directory());
                yield Files.isDirectory(directory)
                        ? new ConfinedRoot(directory).resolve(secret.key()).map(ConfinedRoot::readBounded)
                        : Optional.empty();
            }
        };
    }
}
