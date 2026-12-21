package nl.metafactory.agentruntime.config;

import nl.metafactory.agentruntime.controlplane.api.ControlPlaneController;
import nl.metafactory.agentruntime.definitionfiles.DefinitionFileConfiguration;
import nl.metafactory.agentruntime.definitionfiles.DefinitionFileController;
import nl.metafactory.common.security.KeycloakRealmRoleConverter;
import nl.metafactory.common.security.ResourceServerSecurityConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

import static nl.metafactory.common.security.OpenJCockpitRoles.ADMIN;
import static nl.metafactory.common.security.OpenJCockpitRoles.VIEWER;

/**
 * {@code ENABLE_KEYCLOAK=true} (default, always in {@code prod}): every API call needs a Keycloak-issued JWT.
 * {@link KeycloakDisabledSecurityConfig} replaces it.
 */
@Configuration
@EnableWebSecurity
@ConditionalOnBooleanProperty(name = SecurityConfig.KEYCLOAK_ENABLED, matchIfMissing = true)
@Import(ResourceServerSecurityConfig.class)
public class SecurityConfig {

    public static final String KEYCLOAK_ENABLED = "openjcockpit.security.keycloak.enabled";

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return ResourceServerSecurityConfig.buildApiChain(http, new KeycloakRealmRoleConverter(), auth -> auth
                .requestMatchers("/actuator/health/readiness", "/actuator/health/liveness").permitAll()
                // static files of the management frontend, which hold no data
                .requestMatchers(HttpMethod.GET, DefinitionFileConfiguration.UI, DefinitionFileConfiguration.UI + "/**")
                        .permitAll()
                // prompts, answers and tool input
                .requestMatchers(HttpMethod.GET, ControlPlaneController.ADMIN_ONLY).hasRole(ADMIN)
                .requestMatchers(HttpMethod.GET, DefinitionFileController.BASE + "/**").hasRole(VIEWER)
                .requestMatchers(DefinitionFileController.BASE + "/**").hasRole(ADMIN)
                .anyRequest().authenticated());
    }
}
