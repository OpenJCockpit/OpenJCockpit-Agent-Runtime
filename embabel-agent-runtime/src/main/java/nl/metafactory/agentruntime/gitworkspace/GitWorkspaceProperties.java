package nl.metafactory.agentruntime.gitworkspace;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConfigurationProperties("openjcockpit.git-workspace")
public class GitWorkspaceProperties {

    private String engineA2aClientId = "openjcockpit-a2a";

    private String gatewayBaseUrl;

    private String gatewayApiKey;

    private String serverId = "openjcockpit_git";

    private Duration timeout = Duration.ofSeconds(120);

    /**
     * Also send the runtime's Keycloak service token ({@code Authorization: Bearer <token>}) on every MCP call, for
     * a proxy that authenticates callers in front of LiteLLM (OAuth2 Proxy). The virtual key is always sent in
     * {@code x-litellm-api-key}. Off: LiteLLM is reached directly with the virtual key only.
     */
    private boolean gatewayKeycloakAuthEnabled = false;

    public String getEngineA2aClientId() { return engineA2aClientId; }
    public void setEngineA2aClientId(String engineA2aClientId) { this.engineA2aClientId = engineA2aClientId; }
    public String getGatewayBaseUrl() { return gatewayBaseUrl; }
    public void setGatewayBaseUrl(String gatewayBaseUrl) { this.gatewayBaseUrl = gatewayBaseUrl; }
    public String getGatewayApiKey() { return gatewayApiKey; }
    public void setGatewayApiKey(String gatewayApiKey) { this.gatewayApiKey = gatewayApiKey; }
    public String getServerId() { return serverId; }
    public void setServerId(String serverId) { this.serverId = serverId; }
    public Duration getTimeout() { return timeout; }
    public void setTimeout(Duration timeout) { this.timeout = timeout; }
    public boolean isGatewayKeycloakAuthEnabled() { return gatewayKeycloakAuthEnabled; }
    public void setGatewayKeycloakAuthEnabled(boolean enabled) { this.gatewayKeycloakAuthEnabled = enabled; }

    @Override
    public String toString() {
        return "GitWorkspaceProperties{engineA2aClientId=" + engineA2aClientId + ", gatewayBaseUrl=" + gatewayBaseUrl
                + ", gatewayApiKey=" + (gatewayApiKey == null ? "null" : "***") + ", serverId=" + serverId
                + ", timeout=" + timeout + ", gatewayKeycloakAuthEnabled=" + gatewayKeycloakAuthEnabled + "}";
    }
}
