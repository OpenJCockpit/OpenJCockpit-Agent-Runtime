package nl.metafactory.agentruntime.gateway;

import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A started mock HTTP server that records every request and answers each with one fixed JSON body. */
final class RecordingServer {

    final MockWebServer server = new MockWebServer();
    final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();

    RecordingServer(String json) {
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                requests.add(request);
                return new MockResponse().setHeader("Content-Type", "application/json").setBody(json);
            }
        });
        try {
            server.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    String url(String path) {
        return server.url(path).toString();
    }

    String root() {
        return url("/").replaceAll("/$", "");
    }

    static final String KEYCLOAK_TOKEN = "{\"access_token\":\"kc-must-not-leave\",\"expires_in\":300}";

    /** No request may carry the internal Keycloak token or the LiteLLM virtual key / its header. */
    static void assertNoGatewayCredentials(List<RecordedRequest> requests, String virtualKey) {
        org.assertj.core.api.Assertions.assertThat(requests).isNotEmpty().allSatisfy(request -> {
            org.assertj.core.api.Assertions.assertThat(request.getHeader("x-litellm-api-key")).isNull();
            org.assertj.core.api.Assertions.assertThat(request.getHeaders().toString())
                    .doesNotContain("kc-must-not-leave").doesNotContain(virtualKey);
        });
    }
}
