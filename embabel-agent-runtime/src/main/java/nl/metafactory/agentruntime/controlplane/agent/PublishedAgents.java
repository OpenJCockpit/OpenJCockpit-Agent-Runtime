package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.resource.ResourceCodec;
import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;
import nl.metafactory.agentruntime.controlplane.spec.AgentBindingSpec;
import nl.metafactory.agentruntime.controlplane.spec.ResourceSpec;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.model.ResolutionFailure;
import nl.metafactory.agentruntime.definition.resolver.PublishedAgentLookup;
import nl.metafactory.agentruntime.definition.runtime.PreparedAgent;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;
import nl.metafactory.common.agentdefinition.Identifiers;
import org.springframework.dao.DataAccessException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** The active versions. Each run reads the one that is active when it starts and keeps it until it ends. */
public class PublishedAgents implements PublishedAgentLookup {

    private final AgentVersions versions;
    private final AgentAssembler assembler;
    private final AgentMarkdownParser agents;
    private final ResourceCodec codec;

    public PublishedAgents(AgentVersions versions, AgentAssembler assembler, AgentMarkdownParser agents,
                           ResourceCodec codec) {
        this.versions = versions;
        this.assembler = assembler;
        this.agents = agents;
        this.codec = codec;
    }

    @Override
    public Optional<PreparedAgent> find(String tenantId, String agentId) {
        return active(agentId).map(version -> prepare(version, tenantId));
    }

    public PreparedAgent prepare(AgentVersions.Version version, String tenantId) {
        var snapshot = versions.snapshot(version);
        return assembler.assemble(snapshot, tenantId, label(snapshot, version.version()), version.contentHash());
    }

    @Override
    public Optional<Card> card(String tenantId, String agentId) {
        return active(agentId).map(version -> {
            var snapshot = versions.snapshot(version);
            if (!snapshot.binding().metadata().tenants().contains(tenantId)) {
                throw new AgentResolutionException(ResolutionFailure.TENANT_FORBIDDEN,
                        "agent " + agentId + " is not published for this tenant");
            }
            return card(snapshot, version);
        });
    }

    @Override
    public List<Card> a2aCards(String tenantId) {
        return read(versions::active).stream().map(version -> Map.entry(versions.snapshot(version), version))
                .filter(agent -> agent.getKey().binding().metadata().tenants().contains(tenantId))
                .filter(agent -> assembler.enabled(agent.getKey()))
                .map(agent -> card(agent.getKey(), agent.getValue())).filter(Card::a2a).toList();
    }

    public List<Card> cards() {
        return versions.active().stream().map(version -> card(versions.snapshot(version), version)).toList();
    }

    /** Agents whose active version is made from the resource, contains it, or refers to it when it is a secret. */
    public List<String> usersOf(ResourceKind kind, String id) {
        if (kind == ResourceKind.AGENT_BINDING) {
            return versions.active(id).map(AgentVersions.Version::agentId).stream().toList();
        }
        return versions.active().stream().filter(version -> {
            var snapshot = versions.snapshot(version);
            return snapshot.find(kind, id).isPresent() || snapshot.resources().stream().anyMatch(item ->
                    codec.typed(ResourceKind.of(item.kind()).orElseThrow(), item.spec()).references()
                            .contains(new ResourceSpec.Reference(kind, id)));
        }).map(AgentVersions.Version::agentId).toList();
    }

    private Card card(AgentSnapshot snapshot, AgentVersions.Version version) {
        var binding = (AgentBindingSpec) codec.typed(ResourceKind.AGENT_BINDING, snapshot.binding().spec());
        String description = snapshot.binding().metadata().description();
        return new Card(version.agentId(), label(snapshot, version.version()),
                description == null ? agents.parse(snapshot.agentMarkdown()).description() : description,
                binding.a2a().enabled());
    }

    private String label(AgentSnapshot snapshot, int version) {
        return agents.parse(snapshot.agentMarkdown()).version() + "-b" + version;
    }

    /** Fails closed: without the database nobody knows whether the agent is published. */
    private Optional<AgentVersions.Version> active(String agentId) {
        return Identifiers.isSlug(agentId) ? read(() -> versions.active(agentId)) : Optional.empty();
    }

    private static <T> T read(Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException e) {
            throw new AgentResolutionException(ResolutionFailure.UNAVAILABLE, "published agents are unavailable");
        }
    }
}
