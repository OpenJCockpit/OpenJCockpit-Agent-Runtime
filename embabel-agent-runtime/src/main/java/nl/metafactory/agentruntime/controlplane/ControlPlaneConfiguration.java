package nl.metafactory.agentruntime.controlplane;

import com.embabel.common.ai.model.ModelProvider;
import io.micrometer.observation.ObservationRegistry;
import nl.metafactory.agentruntime.controlplane.agent.A2aRegistry;
import nl.metafactory.agentruntime.controlplane.agent.AgentAssembler;
import nl.metafactory.agentruntime.controlplane.agent.AgentPublishing;
import nl.metafactory.agentruntime.controlplane.agent.AgentSnapshots;
import nl.metafactory.agentruntime.controlplane.agent.AgentVersions;
import nl.metafactory.agentruntime.controlplane.agent.PublishedAgents;
import nl.metafactory.agentruntime.controlplane.api.RuntimeSettings;
import nl.metafactory.agentruntime.controlplane.governance.Approvals;
import nl.metafactory.agentruntime.controlplane.history.AuditLog;
import nl.metafactory.agentruntime.controlplane.history.Executions;
import nl.metafactory.agentruntime.controlplane.llm.ChatModels;
import nl.metafactory.agentruntime.controlplane.llm.ModelRouter;
import nl.metafactory.agentruntime.controlplane.llm.ProviderProbe;
import nl.metafactory.agentruntime.controlplane.mcp.McpConnections;
import nl.metafactory.agentruntime.controlplane.resource.ResourceCodec;
import nl.metafactory.agentruntime.controlplane.resource.ResourceService;
import nl.metafactory.agentruntime.controlplane.resource.ResourceStore;
import nl.metafactory.agentruntime.controlplane.secret.SecretProperties;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.secret.SecretVault;
import nl.metafactory.agentruntime.config.AiProvider;
import nl.metafactory.agentruntime.config.SecurityConfig;
import nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties;
import nl.metafactory.agentruntime.definition.guardrail.GuardrailPolicyEnforcer;
import nl.metafactory.agentruntime.definition.resolver.ModelAliasCatalog;
import nl.metafactory.agentruntime.definition.runtime.AgentRunService;
import nl.metafactory.agentruntime.definition.skill.LocalSkillInventory;
import nl.metafactory.agentruntime.definition.source.LocalMarkdownAgentDefinitionProvider;
import nl.metafactory.agentruntime.definition.tool.ToolRegistry;
import nl.metafactory.agentruntime.management.AgentServiceClient;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;
import nl.metafactory.common.agentdefinition.ConfinedRoot;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;

/** The agent control plane: managed resources, published agents and their governance. */
@Configuration
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.enabled", havingValue = "true")
@EnableConfigurationProperties(SecretProperties.class)
public class ControlPlaneConfiguration {

    private static final Clock CLOCK = Clock.systemUTC();

    @Bean
    ResourceCodec resourceCodec() {
        return new ResourceCodec();
    }

    @Bean
    ResourceStore resourceStore(ConfinedRoot root, ResourceCodec codec) {
        return new ResourceStore(root, codec);
    }

    @Bean
    SecretVault secretVault(JdbcClient jdbc, SecretProperties properties) {
        return new SecretVault(jdbc, properties.key(), CLOCK);
    }

    @Bean
    SecretResolver secretResolver(ResourceStore resources, SecretVault vault, SecretProperties properties) {
        return new SecretResolver(resources, vault, properties, System::getenv);
    }

    @Bean
    ModelRouter modelRouter(ObjectProvider<ModelProvider> models, ObjectProvider<ObservationRegistry> observations,
                            SecretResolver secrets) {
        return new ModelRouter(models::getObject,
                new ChatModels(observations.getIfAvailable(() -> ObservationRegistry.NOOP)), secrets);
    }

    @Bean
    ProviderProbe providerProbe(SecretResolver secrets) {
        return new ProviderProbe(secrets, CLOCK);
    }

    @Bean
    McpConnections mcpConnections(SecretResolver secrets) {
        return new McpConnections(secrets, CLOCK);
    }

    @Bean
    A2aRegistry a2aRegistry(SecretResolver secrets) {
        return new A2aRegistry(secrets);
    }

    @Bean
    Executions executions(JdbcClient jdbc, @Value("${openjcockpit.executions.retention:30d}") Duration retention) {
        return new Executions(jdbc, CLOCK, retention);
    }

    @Bean
    AuditLog auditLog(JdbcClient jdbc) {
        return new AuditLog(jdbc, CLOCK);
    }

    @Bean
    Approvals approvals(JdbcClient jdbc, @Value("${openjcockpit.approvals.poll-interval:1s}") Duration pollInterval) {
        return new Approvals(jdbc, CLOCK, pollInterval);
    }

    @Bean
    AgentVersions agentVersions(JdbcClient jdbc, PlatformTransactionManager transactions) {
        return new AgentVersions(jdbc, new TransactionTemplate(transactions), CLOCK);
    }

    @Bean
    AgentSnapshots agentSnapshots(ResourceStore resources, LocalMarkdownAgentDefinitionProvider agents,
                                  LocalSkillInventory skills, ToolRegistry tools, GuardrailPolicyEnforcer guardrails,
                                  ModelAliasCatalog roles, SecretResolver secrets) {
        return new AgentSnapshots(resources, agents, skills, tools, guardrails, roles, secrets);
    }

    @Bean
    AgentAssembler agentAssembler(ResourceStore resources, ResourceCodec codec, AgentSnapshots snapshots,
                                  AgentMarkdownParser agents, ModelRouter models, ToolRegistry tools, McpConnections mcp,
                                  GuardrailPolicyEnforcer guardrails, Approvals approvals, AgentServiceClient agentService) {
        return new AgentAssembler(resources, codec, snapshots, agents, models, tools, mcp, guardrails, approvals,
                agentService.configured(), CLOCK);
    }

    @Bean
    PublishedAgents publishedAgents(AgentVersions versions, AgentAssembler assembler, AgentMarkdownParser agents,
                                    ResourceCodec codec) {
        return new PublishedAgents(versions, assembler, agents, codec);
    }

    @Bean
    ResourceService resourceService(ResourceStore store, ResourceCodec codec, SecretVault vault, AuditLog audit,
                                    GuardrailPolicyEnforcer guardrails, PublishedAgents published) {
        return new ResourceService(store, codec, vault, audit, guardrails.ids(), published::usersOf);
    }

    @Bean
    AgentPublishing agentPublishing(AgentSnapshots snapshots, AgentAssembler assembler, AgentVersions versions,
                                    PublishedAgents published, AgentRunService runs, AuditLog audit) {
        return new AgentPublishing(snapshots, assembler, versions, published, runs, audit);
    }

    @Bean
    RuntimeSettings runtimeSettings(AgentServiceClient agentService, Environment environment, ModelAliasCatalog roles,
                                    GuardrailPolicyEnforcer guardrails, AgentDefinitionProperties definitions,
                                    SecretVault vault, SecretProperties secrets) {
        String url = environment.getProperty("spring.datasource.url", "");
        return new RuntimeSettings(agentService.configured(), AiProvider.of(environment).label(),
                roles.aliases().stream().sorted().toList(), guardrails.ids().stream().sorted().toList(),
                definitions.getA2a().isEnabled(), definitions.getA2a().getPublicBaseUrl(),
                environment.getProperty(SecurityConfig.KEYCLOAK_ENABLED, Boolean.class, true), vault.available(),
                secrets.envNames(), secrets.directory(),
                url.startsWith("jdbc:postgresql:") ? "POSTGRESQL" : url.startsWith("jdbc:h2:file:") ? "FILE" : "MEMORY");
    }
}
