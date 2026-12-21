package nl.metafactory.agentruntime.controlplane.spec;

/**
 * Where a credential comes from, never the credential itself.
 *
 * @param key the environment variable or file name; not used for a stored secret
 */
public record SecretSpec(Source source, String key) implements ResourceSpec {

    public enum Source { ENV, FILE, STORED }

    @Override
    public void validate() {
        ResourceSpec.required(source, "source");
        if (source != Source.STORED) {
            ResourceSpec.required(key, "key");
            ResourceSpec.require(key.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*"), "key is not a valid name");
        }
    }
}
