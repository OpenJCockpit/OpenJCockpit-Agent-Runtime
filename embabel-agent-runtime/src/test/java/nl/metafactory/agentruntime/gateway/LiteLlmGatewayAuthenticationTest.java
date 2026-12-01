package nl.metafactory.agentruntime.gateway;

import nl.metafactory.common.oauth.ClientCredentialsTokens;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LiteLlmGatewayAuthenticationTest {

    private static final ClientCredentialsTokens UNCONFIGURED =
            new ClientCredentialsTokens(new ClientCredentialsTokens.Config(null, "rt", null));

    @Test
    void disabledNeverProducesAServiceAuthorization() {
        var disabled = LiteLlmGatewayAuthentication.of(false, UNCONFIGURED);

        assertThat(disabled.keycloakAuthEnabled()).isFalse();
        assertThat(disabled.serviceIdentityConfigured()).isFalse();
        assertThat(disabled.mcpAuthorization().get()).isEmpty();
        assertThat(disabled.sdkApiKey("sk-vk")).isEqualTo("sk-vk");
        assertThatThrownBy(disabled::serviceAuthorization).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("disabled");
    }

    @Test
    void enabledWithoutAServiceIdentityRefusesInsteadOfSendingNothing() {
        var enabled = LiteLlmGatewayAuthentication.of(true, UNCONFIGURED);

        assertThat(enabled.serviceIdentityConfigured()).isFalse();
        assertThat(enabled.sdkApiKey("sk-vk")).isEmpty();
        assertThatThrownBy(() -> enabled.mcpAuthorization().get()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no Keycloak service identity");
    }

    @Test
    void thePropertiesDefaultToDisabled() {
        var properties = new LlmGatewayProperties();

        assertThat(properties.isKeycloakAuthEnabled()).isFalse();
        properties.setKeycloakAuthEnabled(true);
        assertThat(properties).hasToString("LlmGatewayProperties{keycloakAuthEnabled=true}");
    }
}
