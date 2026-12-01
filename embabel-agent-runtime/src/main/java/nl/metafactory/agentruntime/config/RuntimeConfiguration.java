package nl.metafactory.agentruntime.config;

import nl.metafactory.agentruntime.definition.runtime.AgentRunService;
import nl.metafactory.agentruntime.definition.runtime.CatalogAgentRuns;
import nl.metafactory.agentruntime.execution.AgentExecutionService;
import nl.metafactory.agentruntime.execution.ExecutionRegistry;
import nl.metafactory.agentruntime.gateway.LiteLlmGatewayAuthentication;
import nl.metafactory.agentruntime.gateway.LlmGatewayProperties;
import nl.metafactory.agentruntime.management.AgentServiceClient;
import nl.metafactory.agentruntime.management.AgentServiceProperties;
import nl.metafactory.agentruntime.workflowrun.WorkflowRunScopeResolver;
import nl.metafactory.common.oauth.ClientCredentialsTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RuntimeConfiguration {

    /**
     * The runtime's one outgoing Keycloak service identity ({@code openjcockpit.agent-service.token-url/client-id/
     * client-secret}). Shared by the management-plane client and the LiteLLM gateway (models and git MCP), so there
     * is one token cache with one refresh cycle. Named so it can never be confused with an inbound caller's token.
     */
    public static final String RUNTIME_SERVICE_TOKENS = "runtimeServiceTokens";

    private static final Logger log = LoggerFactory.getLogger(RuntimeConfiguration.class);

    @Bean(RUNTIME_SERVICE_TOKENS)
    ClientCredentialsTokens runtimeServiceTokens(AgentServiceProperties properties) {
        return AgentServiceClient.serviceTokens(properties);
    }

    @Bean
    AgentServiceClient agentServiceClient(AgentServiceProperties properties,
                                          @Qualifier(RUNTIME_SERVICE_TOKENS) ClientCredentialsTokens serviceTokens,
                                          @Value("${" + SecurityConfig.KEYCLOAK_ENABLED + ":true}") boolean keycloak) {
        return keycloak ? new AgentServiceClient(properties, serviceTokens) : AgentServiceClient.unavailable();
    }

    /** Authentication of every LiteLLM-backed model ({@code openjcockpit.llm.gateway.keycloak-auth-enabled}). */
    @Bean
    LiteLlmGatewayAuthentication liteLlmGatewayAuthentication(
            LlmGatewayProperties properties,
            @Qualifier(RUNTIME_SERVICE_TOKENS) ClientCredentialsTokens serviceTokens) {
        var authentication = LiteLlmGatewayAuthentication.of(properties.isKeycloakAuthEnabled(), serviceTokens);
        if (authentication.keycloakAuthEnabled()) {
            log.info("LiteLLM model gateway: Keycloak service authentication enabled (service identity {})",
                    authentication.serviceIdentityConfigured() ? "configured"
                            : "NOT configured: every model call will be refused");
        } else {
            log.info("LiteLLM model gateway: Keycloak service authentication disabled (virtual key only)");
        }
        return authentication;
    }

    @Bean
    WorkflowRunScopeResolver workflowRunScopeResolver(AgentServiceClient agentService) {
        return new WorkflowRunScopeResolver(agentService);
    }

    @Bean
    ExecutionRegistry executionRegistry() {
        return new ExecutionRegistry();
    }

    @Bean
    @ConditionalOnProperty(name = "openjcockpit.agent-definitions.enabled", havingValue = "true")
    AgentExecutionService agentExecutionService(AgentRunService served, CatalogAgentRuns catalog,
                                                WorkflowRunScopeResolver scopes, ExecutionRegistry registry) {
        return new AgentExecutionService(served, catalog, scopes, registry);
    }
}
