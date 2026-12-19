package nl.metafactory.agentruntime.definitionfiles;

import nl.metafactory.agentruntime.definition.skill.SkillMarkdownParser;
import nl.metafactory.common.agentdefinition.AgentMarkdownParser;
import nl.metafactory.common.agentdefinition.ConfinedRoot;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;

/** The management frontend ({@code /management-ui/}, public) and its API, on top of the local definition root. */
@Configuration
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.enabled", havingValue = "true")
public class DefinitionFileConfiguration implements WebMvcConfigurer {

    /** Public: the dashboard loads the federation manifest and the scripts without a token. */
    public static final String UI = "/management-ui";

    private final String uiLocation;

    public DefinitionFileConfiguration(@Value("${openjcockpit.management-ui.location}") String uiLocation) {
        this.uiLocation = uiLocation.endsWith("/") ? uiLocation : uiLocation + "/";
    }

    @Bean
    DefinitionFileStore definitionFileStore(ConfinedRoot root, AgentMarkdownParser agents, SkillMarkdownParser skills) {
        return new DefinitionFileStore(root, agents, skills);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // file names under assets/ contain a content hash; everything else must be fresh after an upgrade
        registry.addResourceHandler(UI + "/assets/**").addResourceLocations(uiLocation + "assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
        registry.addResourceHandler(UI + "/**").addResourceLocations(uiLocation)
                .setCacheControl(CacheControl.noStore());
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addRedirectViewController(UI, UI + "/");
        registry.addViewController(UI + "/").setViewName("forward:" + UI + "/index.html");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping(UI + "/**").allowedOrigins("*").allowedMethods("GET", "HEAD");
    }
}
