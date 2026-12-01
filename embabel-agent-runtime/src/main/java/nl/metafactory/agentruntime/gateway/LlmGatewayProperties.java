package nl.metafactory.agentruntime.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Authentication of the LiteLLM model gateway ({@code openjcockpit.llm.gateway}). Applies to every LiteLLM-backed
 * model: the coding/default model and the agent model aliases ({@code agent-definitions.litellm.gateway-model-aliases}).
 * The gateway URL and virtual key stay where they are ({@code base-url}/{@code api-key},
 * {@code agent-definitions.litellm.model-gateway-url}/{@code model-gateway-key}).
 */
@Component
@ConfigurationProperties("openjcockpit.llm.gateway")
public class LlmGatewayProperties {

    /**
     * Also send the runtime's Keycloak service token ({@code Authorization: Bearer <token>}) on every model call,
     * for a proxy that authenticates callers in front of LiteLLM (OAuth2 Proxy). The virtual key moves to
     * {@code x-litellm-api-key}. Off: LiteLLM is reached directly with the virtual key only.
     */
    private boolean keycloakAuthEnabled = false;

    public boolean isKeycloakAuthEnabled() { return keycloakAuthEnabled; }
    public void setKeycloakAuthEnabled(boolean keycloakAuthEnabled) { this.keycloakAuthEnabled = keycloakAuthEnabled; }

    @Override
    public String toString() {
        return "LlmGatewayProperties{keycloakAuthEnabled=" + keycloakAuthEnabled + "}";
    }
}
