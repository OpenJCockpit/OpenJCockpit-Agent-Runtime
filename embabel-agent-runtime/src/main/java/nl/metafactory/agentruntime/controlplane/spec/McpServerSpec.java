package nl.metafactory.agentruntime.controlplane.spec;

import nl.metafactory.agentruntime.controlplane.resource.ResourceKind;

import java.util.List;
import java.util.Map;

/**
 * A remote MCP server. Local processes (stdio) are not supported: they would let an administrator of the dashboard run
 * programs inside the runtime.
 *
 * @param credentialHeader header that carries the credential; by default {@code Authorization: Bearer <credential>}
 */
public record McpServerSpec(Transport transport, String url, String credentialRef, String credentialHeader,
                            Map<String, String> headers, Integer timeoutSeconds) implements ResourceSpec {

    public enum Transport { STREAMABLE_HTTP, SSE }

    public McpServerSpec {
        headers = ResourceSpec.map(headers);
    }

    @Override
    public void validate() {
        ResourceSpec.required(transport, "transport");
        ResourceSpec.httpUrl(url, "url");
        ResourceSpec.slug(credentialRef, "credentialRef");
        ResourceSpec.require(credentialHeader == null || credentialHeader.matches("[A-Za-z0-9-]+"),
                "credentialHeader is not a valid header name");
        ResourceSpec.headers(headers);
        ResourceSpec.positive(timeoutSeconds, "timeoutSeconds");
    }

    @Override
    public List<Reference> references() {
        return ResourceSpec.reference(ResourceKind.SECRET, credentialRef);
    }

    public int timeout() {
        return timeoutSeconds == null ? 30 : timeoutSeconds;
    }
}
