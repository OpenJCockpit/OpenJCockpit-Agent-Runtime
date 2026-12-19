package nl.metafactory.agentruntime.registration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Who this runtime is to the agent service, and where the agent service reaches it. */
@Component
@ConfigurationProperties("openjcockpit.runtime")
public class RuntimeIdentityProperties {

    /** Unique per runtime; part of its address in the dashboard. */
    private String id = "main";

    private String name = "Agent runtime";

    /** Address the agent service reaches this runtime on; blank: the runtime does not register. */
    private String baseUrl;

    /** Pause between attempts until the agent service acknowledges the registration. */
    private Duration retryInterval = Duration.ofSeconds(10);

    /** Pause between registrations after that, so an agent service that lost its database learns of the runtime again. */
    private Duration refreshInterval = Duration.ofMinutes(5);

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public Duration getRetryInterval() { return retryInterval; }
    public void setRetryInterval(Duration retryInterval) { this.retryInterval = retryInterval; }
    public Duration getRefreshInterval() { return refreshInterval; }
    public void setRefreshInterval(Duration refreshInterval) { this.refreshInterval = refreshInterval; }
}
