package nl.metafactory.agentruntime.definition.resolver;

import nl.metafactory.agentruntime.definition.runtime.PreparedAgent;

import java.util.List;
import java.util.Optional;

/** Agents published in this runtime. They take precedence over a definition file with a tenant binding. */
public interface PublishedAgentLookup {

    /** What others may know of an agent, without preparing it to run. */
    record Card(String agentId, String version, String description, boolean a2a) {
    }

    PublishedAgentLookup NONE = new PublishedAgentLookup() {
        @Override
        public Optional<PreparedAgent> find(String tenantId, String agentId) {
            return Optional.empty();
        }

        @Override
        public Optional<Card> card(String tenantId, String agentId) {
            return Optional.empty();
        }

        @Override
        public List<Card> a2aCards(String tenantId) {
            return List.of();
        }
    };

    /** Empty when the agent has no active version; refuses a tenant it is not published for. */
    Optional<PreparedAgent> find(String tenantId, String agentId);

    Optional<Card> card(String tenantId, String agentId);

    /** The agents this tenant may call over A2A. */
    List<Card> a2aCards(String tenantId);
}
