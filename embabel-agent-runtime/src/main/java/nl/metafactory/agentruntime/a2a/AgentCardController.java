package nl.metafactory.agentruntime.a2a;

import nl.metafactory.agentruntime.definition.config.AgentDefinitionProperties;
import nl.metafactory.agentruntime.definition.model.AgentResolutionException;
import nl.metafactory.agentruntime.definition.resolver.AgentDefinitionResolver;
import nl.metafactory.agentruntime.definition.resolver.PublishedAgentLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

@RestController
@ConditionalOnProperty(name = "openjcockpit.agent-definitions.a2a.enabled", havingValue = "true")
public class AgentCardController {

    private static final Logger log = LoggerFactory.getLogger(AgentCardController.class);

    private final AgentDefinitionResolver resolver;
    private final AgentDefinitionProperties properties;
    private final PublishedAgentLookup published;
    private final JsonMapper json = JsonMapper.builder().build();

    public AgentCardController(AgentDefinitionResolver resolver, AgentDefinitionProperties properties,
                               PublishedAgentLookup published) {
        this.published = published;
        this.resolver = resolver;
        this.properties = properties;
    }

    /**
     * The cards of the agents published in this runtime that the caller's tenant may call; the agent service offers
     * them in the workflow designer. Agents that only have a definition file are not listed.
     */
    @GetMapping(path = "/a2a", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<JsonNode>> cards(@AuthenticationPrincipal Jwt jwt) {
        String tenant = jwt == null ? null : jwt.getClaimAsString(properties.getTenantClaim());
        if (tenant == null || tenant.isBlank()) {
            log.warn("a2a.cards.refused reason=missing-tenant-claim");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        try {
            return ResponseEntity.ok(published.a2aCards(tenant).stream()
                    .map(card -> build(card.agentId(), card.version(), card.description())).toList());
        } catch (AgentResolutionException e) {
            log.warn("a2a.cards.unavailable failure={}", e.failure());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
    }

    @GetMapping(path = {"/a2a/{agentId}/.well-known/agent-card.json", "/a2a/{agentId}/.well-known/agent.json"},
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<JsonNode> card(@PathVariable String agentId, @AuthenticationPrincipal Jwt jwt) {
        String tenant = jwt == null ? null : jwt.getClaimAsString(properties.getTenantClaim());
        try {
            var published = this.published.card(tenant, agentId);
            if (published.isPresent()) {
                return published.filter(PublishedAgentLookup.Card::a2a)
                        .map(card -> ResponseEntity.ok(build(card.agentId(), card.version(), card.description())))
                        .orElseGet(() -> ResponseEntity.notFound().build());
            }
            var prepared = resolver.resolve(tenant, agentId);
            return ResponseEntity.ok(build(prepared.definition().agentId(), prepared.definition().version(),
                    prepared.description()));
        } catch (AgentResolutionException e) {
            log.info("a2a.card.refused agentId={} failure={}", agentId, e.failure());
            return ResponseEntity.notFound().build();
        }
    }

    JsonNode build(String agentId, String version, String description) {
        String base = properties.getA2a().getPublicBaseUrl().replaceAll("/+$", "");
        String text = description == null || description.isBlank() ? "Configuration-driven agent " + agentId : description;
        ObjectNode card = json.createObjectNode();
        card.put("protocolVersion", A2AProtocol.PROTOCOL_VERSION);
        card.put("name", agentId);
        card.put("description", text);
        card.put("url", base + "/a2a/" + agentId);
        card.put("preferredTransport", A2AProtocol.TRANSPORT);
        card.put("version", version);
        var caps = card.putObject("capabilities");
        caps.put("streaming", false);
        caps.put("pushNotifications", false);
        caps.put("stateTransitionHistory", false);
        card.putArray("defaultInputModes").add("text/plain");
        card.putArray("defaultOutputModes").add("text/plain");
        var skill = card.putArray("skills").addObject();
        skill.put("id", agentId);
        skill.put("name", agentId);
        skill.put("description", text);
        skill.putArray("tags").add("configuration-driven");
        skill.putArray("inputModes").add("text/plain");
        skill.putArray("outputModes").add("text/plain");
        var schemes = card.putObject("securitySchemes").putObject("bearer");
        schemes.put("type", "http");
        schemes.put("scheme", "bearer");
        schemes.put("bearerFormat", "JWT");
        card.putArray("security").addObject().putArray("bearer");
        card.put("supportsAuthenticatedExtendedCard", false);
        return card;
    }
}
