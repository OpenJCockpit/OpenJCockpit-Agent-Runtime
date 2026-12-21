package nl.metafactory.agentruntime.controlplane.spec;

import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * A model with its settings: either a model at a provider, or {@code role}, a model the runtime's own configuration
 * provides ({@code embabel.models.llms}, e.g. {@code agent-chat} through LiteLLM).
 *
 * @param fallbacks profiles tried in order when a call to this model fails
 */
public record ModelProfileSpec(String providerRef, String model, String role, Double temperature, Double topP,
                               Integer maxTokens, Set<Capability> capabilities, List<String> fallbacks)
        implements ResourceSpec {

    public ModelProfileSpec {
        capabilities = ResourceSpec.set(capabilities);
        fallbacks = ResourceSpec.list(fallbacks);
    }

    @Override
    public void validate() {
        ResourceSpec.require((role == null) != (providerRef == null), "choose either a provider or a role");
        if (role == null) {
            ResourceSpec.slug(providerRef, "providerRef");
            ResourceSpec.required(model, "model");
        } else {
            ResourceSpec.require(model == null, "a role already decides the model");
        }
        ResourceSpec.require(temperature == null || temperature >= 0 && temperature <= 2, "temperature must be 0 to 2");
        ResourceSpec.require(topP == null || topP > 0 && topP <= 1, "topP must be above 0 and at most 1");
        ResourceSpec.positive(maxTokens, "maxTokens");
        fallbacks.forEach(id -> ResourceSpec.slug(id, "fallbacks"));
    }

    @Override
    public List<Reference> references() {
        return Stream.concat(ResourceSpec.reference(ResourceKind.LLM_PROVIDER, providerRef).stream(),
                fallbacks.stream().map(id -> new Reference(ResourceKind.MODEL_PROFILE, id))).toList();
    }
}
