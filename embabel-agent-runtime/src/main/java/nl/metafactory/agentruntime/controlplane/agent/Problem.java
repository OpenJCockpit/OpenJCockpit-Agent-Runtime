package nl.metafactory.agentruntime.controlplane.agent;

/**
 * Something wrong with an agent's configuration. A warning does not stop it from being published.
 *
 * @param field the setting it belongs to, named as in the binding
 */
public record Problem(Severity severity, String field, String message) {

    public enum Severity { ERROR, WARNING }

    static Problem error(String field, String message) {
        return new Problem(Severity.ERROR, field, message);
    }

    static Problem warning(String field, String message) {
        return new Problem(Severity.WARNING, field, message);
    }
}
