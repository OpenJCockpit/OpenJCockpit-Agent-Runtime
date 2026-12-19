package nl.metafactory.agentruntime.registration;

import nl.metafactory.agentruntime.config.RuntimeConfiguration;
import nl.metafactory.agentruntime.config.SecurityConfig;
import nl.metafactory.agentruntime.management.AgentServiceProperties;
import nl.metafactory.common.agentruntime.AgentRuntimeApi;
import nl.metafactory.common.agentruntime.AgentRuntimeRegistration;
import nl.metafactory.common.oauth.ClientCredentialsTokens;
import nl.metafactory.common.oauth.ServiceRestClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Reports this runtime to the agent service once it can serve requests, and keeps trying until that is acknowledged.
 * From then on the agent service checks the runtime's readiness itself. Never affects the runtime's own health.
 */
@Component
public class RuntimeRegistrar {

    private static final Logger log = LoggerFactory.getLogger(RuntimeRegistrar.class);

    private final RuntimeIdentityProperties identity;
    private final RestClient agentService;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("runtime-registration").factory());
    private boolean registered;

    @Autowired
    public RuntimeRegistrar(RuntimeIdentityProperties identity, AgentServiceProperties service,
                            @Qualifier(RuntimeConfiguration.RUNTIME_SERVICE_TOKENS) ClientCredentialsTokens tokens,
                            @Value("${" + SecurityConfig.KEYCLOAK_ENABLED + ":true}") boolean keycloak) {
        this(identity, client(service, tokens, keycloak));
    }

    RuntimeRegistrar(RuntimeIdentityProperties identity, RestClient agentService) {
        this.identity = identity;
        this.agentService = agentService;
    }

    private static RestClient client(AgentServiceProperties service, ClientCredentialsTokens tokens, boolean keycloak) {
        if (blank(service.getBaseUrl())) {
            return null;
        }
        return keycloak
                ? ServiceRestClients.create(service.getBaseUrl(), tokens, service.getConnectTimeout(), service.getReadTimeout())
                : ServiceRestClients.create(service.getBaseUrl(), service.getConnectTimeout(), service.getReadTimeout());
    }

    boolean enabled() {
        return agentService != null && !blank(identity.getBaseUrl());
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (enabled()) {
            scheduler.execute(this::registerAndReschedule);
        } else {
            log.info("runtime.registration.disabled: no agent service or no own base URL configured");
        }
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }

    private void registerAndReschedule() {
        Duration pause = register() ? identity.getRefreshInterval() : identity.getRetryInterval();
        if (!scheduler.isShutdown()) {
            scheduler.schedule(this::registerAndReschedule, pause.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /** One attempt; true when the agent service acknowledged it. */
    boolean register() {
        try {
            agentService.put().uri(AgentRuntimeApi.RUNTIME_REGISTRATION, identity.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new AgentRuntimeRegistration(identity.getName(), identity.getBaseUrl()))
                    .retrieve().toBodilessEntity();
        } catch (RuntimeException e) {
            log.warn("runtime.registration.failed id={} error={}", identity.getId(), e.getClass().getSimpleName());
            registered = false;
            return false;
        }
        if (!registered) {
            log.info("runtime.registration.acknowledged id={} name={}", identity.getId(), identity.getName());
        }
        registered = true;
        return true;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
