package nl.metafactory.agentruntime.controlplane.agent;

import nl.metafactory.agentruntime.controlplane.resource.ResourceDocument;
import nl.metafactory.agentruntime.controlplane.secret.SecretResolver;
import nl.metafactory.agentruntime.controlplane.spec.A2aAgentSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.time.Duration;

/** Reads the Agent Card of an agent elsewhere. */
public class A2aRegistry {

    private static final Logger log = LoggerFactory.getLogger(A2aRegistry.class);

    /** @param error why there is no card, or null */
    public record Discovery(JsonNode card, String error) {
    }

    private final SecretResolver secrets;
    private final RestClient http;

    public A2aRegistry(SecretResolver secrets) {
        this.secrets = secrets;
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build());
        requests.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(requests).build();
    }

    public Discovery discover(ResourceDocument document) {
        var agent = document.spec(A2aAgentSpec.class);
        try {
            String credential = secrets.resolve(agent.credentialRef());
            var card = http.get().uri(agent.cardUrl()).headers(headers -> {
                if (credential != null) {
                    headers.setBearerAuth(credential);
                }
            }).retrieve().body(JsonNode.class);
            return card != null && card.hasNonNull("name") && card.hasNonNull("url") ? new Discovery(card, null)
                    : new Discovery(null, "the address does not return an Agent Card");
        } catch (SecretResolver.SecretUnavailableException e) {
            return new Discovery(null, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("a2a.discovery.failed agent={} error={}", document.id(), e.getClass().getSimpleName());
            return new Discovery(null, "the Agent Card could not be read");
        }
    }
}
