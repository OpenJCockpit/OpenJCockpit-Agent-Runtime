package nl.metafactory.agentruntime.config;

import nl.metafactory.agentruntime.gateway.LlmGatewayProperties;
import nl.metafactory.common.oauth.ClientCredentialsTokens;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeConfigurationGatewayTest {

    private static LlmGatewayProperties enabled(boolean enabled) {
        var properties = new LlmGatewayProperties();
        properties.setKeycloakAuthEnabled(enabled);
        return properties;
    }

    @Test
    void theGatewayAuthenticationFollowsTheSwitchAndReportsAMissingIdentity() {
        var config = new RuntimeConfiguration();
        var unconfigured = new ClientCredentialsTokens(new ClientCredentialsTokens.Config(null, "rt", null));
        var configured = new ClientCredentialsTokens(new ClientCredentialsTokens.Config("http://kc/token", "rt", "s"));

        assertThat(config.liteLlmGatewayAuthentication(enabled(false), configured).keycloakAuthEnabled()).isFalse();
        var withIdentity = config.liteLlmGatewayAuthentication(enabled(true), configured);
        assertThat(withIdentity.keycloakAuthEnabled()).isTrue();
        assertThat(withIdentity.serviceIdentityConfigured()).isTrue();
        var withoutIdentity = config.liteLlmGatewayAuthentication(enabled(true), unconfigured);
        assertThat(withoutIdentity.keycloakAuthEnabled()).isTrue();
        assertThat(withoutIdentity.serviceIdentityConfigured()).isFalse();
    }
}
