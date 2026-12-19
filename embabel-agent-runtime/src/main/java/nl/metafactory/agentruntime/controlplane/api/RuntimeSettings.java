package nl.metafactory.agentruntime.controlplane.api;

import java.util.List;

/**
 * How the runtime is configured. It is read-only: these come from environment variables and need a restart.
 *
 * @param integrated     connected to an agent service, which then also decides about every tool call
 * @param modelRoles     usable as {@code role} in a model profile
 * @param guardrails     built in, usable in a binding by name
 * @param secretStorage  secrets can be stored, not only referred to
 * @param secretEnvNames environment variables a secret may refer to
 */
public record RuntimeSettings(boolean integrated, String aiProvider, List<String> modelRoles, List<String> guardrails,
                              boolean a2a, String a2aBaseUrl, boolean authentication, boolean secretStorage,
                              List<String> secretEnvNames, String secretDirectory, String database) {
}
