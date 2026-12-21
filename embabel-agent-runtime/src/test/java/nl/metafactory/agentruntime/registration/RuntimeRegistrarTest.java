package nl.metafactory.agentruntime.registration;

import nl.metafactory.agentruntime.management.AgentServiceProperties;
import nl.metafactory.common.oauth.ClientCredentialsTokens;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeRegistrarTest {

    private final RuntimeIdentityProperties identity = new RuntimeIdentityProperties();
    private MockWebServer server;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        identity.setId("rt-1");
        identity.setName("Runtime one");
        identity.setBaseUrl("http://runtime:8082");
        identity.setRetryInterval(Duration.ofMillis(10));
        identity.setRefreshInterval(Duration.ofMillis(10));
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    private RuntimeRegistrar registrar(String agentService, boolean keycloak) {
        var service = new AgentServiceProperties();
        service.setBaseUrl(agentService);
        var tokens = new ClientCredentialsTokens(new ClientCredentialsTokens.Config(null, null, null));
        return new RuntimeRegistrar(identity, service, tokens, keycloak);
    }

    @Test
    void registersAgainUntilAcknowledgedAndKeepsRefreshing() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503));
        server.enqueue(new MockResponse().setResponseCode(204));
        server.enqueue(new MockResponse().setResponseCode(204));
        var registrar = registrar(server.url("/").toString(), false);

        registrar.start();
        for (int attempt = 0; attempt < 3; attempt++) {
            var request = server.takeRequest(5, TimeUnit.SECONDS);
            assertThat(request.getMethod() + " " + request.getPath()).isEqualTo("PUT /internal/agent-runtime/v1/runtimes/rt-1");
            assertThat(request.getBody().readUtf8()).contains("\"name\":\"Runtime one\"", "\"baseUrl\":\"http://runtime:8082\"");
        }
        registrar.stop();
    }

    @Test
    void sendsNothingWithoutAServiceIdentityWhenKeycloakIsOn() {
        var registrar = registrar(server.url("/").toString(), true);

        assertThat(registrar.register()).isFalse();
        assertThat(server.getRequestCount()).isZero();
        registrar.stop();
    }

    @Test
    void staysSilentWithoutAnAgentServiceOrAnOwnAddress() {
        assertThat(registrar(" ", true).enabled()).isFalse();
        identity.setBaseUrl("");
        var registrar = registrar(server.url("/").toString(), false);
        assertThat(registrar.enabled()).isFalse();
        registrar.start();
        assertThat(server.getRequestCount()).isZero();
        registrar.stop();
    }
}
