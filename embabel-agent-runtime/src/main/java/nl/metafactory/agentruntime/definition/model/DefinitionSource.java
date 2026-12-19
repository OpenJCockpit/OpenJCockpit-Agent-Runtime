package nl.metafactory.agentruntime.definition.model;

public enum DefinitionSource {
    REMOTE_LITELLM,
    LAST_KNOWN_GOOD,
    LOCAL,
    /** A version published in this runtime's control plane. */
    PUBLISHED
}
