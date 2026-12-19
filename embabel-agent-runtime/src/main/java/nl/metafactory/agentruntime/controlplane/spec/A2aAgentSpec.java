package nl.metafactory.agentruntime.controlplane.spec;

import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;

import java.util.List;

/** An agent elsewhere, known by the address of its Agent Card. */
public record A2aAgentSpec(String cardUrl, String credentialRef) implements ResourceSpec {

    @Override
    public void validate() {
        ResourceSpec.httpUrl(cardUrl, "cardUrl");
        ResourceSpec.slug(credentialRef, "credentialRef");
    }

    @Override
    public List<Reference> references() {
        return ResourceSpec.reference(ResourceKind.SECRET, credentialRef);
    }
}
