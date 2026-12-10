package nl.metafactory.agentruntime.definition.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Component
@Validated
@ConfigurationProperties("openjcockpit.agent-definitions")
public class AgentDefinitionProperties {

    public enum SourceKind { REMOTE, LAST_KNOWN_GOOD, LOCAL }

    private boolean enabled = false;

    private String localRoot;

    @NotEmpty
    private List<SourceKind> sourcePriority = new ArrayList<>(
            List.of(SourceKind.REMOTE, SourceKind.LAST_KNOWN_GOOD, SourceKind.LOCAL));

    @NotEmpty
    private String tenantClaim = "tenant_id";

    @NotNull
    private List<String> mandatoryGuardrails = new ArrayList<>();

    @Valid
    @NotNull
    private Fallback fallback = new Fallback();

    @Valid
    @NotNull
    private Cache cache = new Cache();

    @Valid
    @NotNull
    private LiteLlm litellm = new LiteLlm();

    @Valid
    @NotNull
    private A2a a2a = new A2a();

    @AssertTrue(message = "openjcockpit.agent-definitions.local-root is required when the feature is enabled")
    public boolean isLocalRootPresentWhenEnabled() {
        return !enabled || (localRoot != null && !localRoot.isBlank());
    }

    @AssertTrue(message = "openjcockpit.agent-definitions.a2a.enabled requires openjcockpit.agent-definitions.enabled")
    public boolean isA2aOnlyWhenEnabled() {
        return a2a == null || !a2a.isEnabled() || enabled;
    }

    @AssertTrue(message = "openjcockpit.agent-definitions.source-priority must not contain duplicates")
    public boolean isSourcePriorityUnique() {
        return sourcePriority == null || sourcePriority.stream().distinct().count() == sourcePriority.size();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getLocalRoot() {
        return localRoot;
    }

    public void setLocalRoot(String localRoot) {
        this.localRoot = localRoot;
    }

    public List<SourceKind> getSourcePriority() {
        return sourcePriority;
    }

    public void setSourcePriority(List<SourceKind> sourcePriority) {
        this.sourcePriority = sourcePriority;
    }

    public String getTenantClaim() {
        return tenantClaim;
    }

    public void setTenantClaim(String tenantClaim) {
        this.tenantClaim = tenantClaim;
    }

    public List<String> getMandatoryGuardrails() {
        return mandatoryGuardrails;
    }

    public void setMandatoryGuardrails(List<String> mandatoryGuardrails) {
        this.mandatoryGuardrails = mandatoryGuardrails;
    }

    public Fallback getFallback() {
        return fallback;
    }

    public void setFallback(Fallback fallback) {
        this.fallback = fallback;
    }

    public Cache getCache() {
        return cache;
    }

    public void setCache(Cache cache) {
        this.cache = cache;
    }

    public LiteLlm getLitellm() {
        return litellm;
    }

    public void setLitellm(LiteLlm litellm) {
        this.litellm = litellm;
    }

    public A2a getA2a() {
        return a2a;
    }

    public void setA2a(A2a a2a) {
        this.a2a = a2a;
    }

    public static class Fallback {

        private boolean onUnavailable = true;

        private boolean onNotFound = false;

        public boolean isOnUnavailable() {
            return onUnavailable;
        }

        public void setOnUnavailable(boolean onUnavailable) {
            this.onUnavailable = onUnavailable;
        }

        public boolean isOnNotFound() {
            return onNotFound;
        }

        public void setOnNotFound(boolean onNotFound) {
            this.onNotFound = onNotFound;
        }
    }

    public static class Cache {

        @NotNull
        private Duration ttl = Duration.ofHours(1);

        private int maxEntries = 256;

        private String directory;

        @AssertTrue(message = "cache.ttl must be positive and cache.max-entries must be > 0")
        public boolean isPositive() {
            return ttl != null && !ttl.isNegative() && !ttl.isZero() && maxEntries > 0;
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public String getDirectory() {
            return directory;
        }

        public void setDirectory(String directory) {
            this.directory = directory;
        }

        public int getMaxEntries() {
            return maxEntries;
        }

        public void setMaxEntries(int maxEntries) {
            this.maxEntries = maxEntries;
        }
    }

    public static class LiteLlm {

        @NotNull
        private java.util.Map<String, String> gatewayGuardrails = new java.util.LinkedHashMap<>();

        @NotNull
        private List<String> gatewayModelAliases = new ArrayList<>();

        private String modelGatewayUrl;

        private String modelGatewayKey;

        private String registryUrl;

        private String registryKey;

        public String getRegistryUrl() {
            return registryUrl;
        }

        public void setRegistryUrl(String registryUrl) {
            this.registryUrl = registryUrl;
        }

        public String getRegistryKey() {
            return registryKey;
        }

        public void setRegistryKey(String registryKey) {
            this.registryKey = registryKey;
        }

        public java.util.Map<String, String> getGatewayGuardrails() {
            return gatewayGuardrails;
        }

        public void setGatewayGuardrails(java.util.Map<String, String> gatewayGuardrails) {
            this.gatewayGuardrails = gatewayGuardrails;
        }

        public List<String> getGatewayModelAliases() {
            return gatewayModelAliases;
        }

        public void setGatewayModelAliases(List<String> gatewayModelAliases) {
            this.gatewayModelAliases = gatewayModelAliases;
        }

        public String getModelGatewayUrl() {
            return modelGatewayUrl;
        }

        public void setModelGatewayUrl(String modelGatewayUrl) {
            this.modelGatewayUrl = modelGatewayUrl;
        }

        public String getModelGatewayKey() {
            return modelGatewayKey;
        }

        public void setModelGatewayKey(String modelGatewayKey) {
            this.modelGatewayKey = modelGatewayKey;
        }

        @Override
        public String toString() {
            return "LiteLlm{modelGatewayUrl=" + modelGatewayUrl + ", modelGatewayKey="
                    + (modelGatewayKey == null ? "null" : "***") + ", registryUrl=" + registryUrl + ", registryKey="
                    + (registryKey == null ? "null" : "***") + "}";
        }
    }

    public static class A2a {

        private boolean enabled = false;

        private String publicBaseUrl;

        @Valid
        @NotNull
        private Tasks tasks = new Tasks();

        @AssertTrue(message = "a2a.public-base-url is required when a2a.enabled=true")
        public boolean isConfiguredWhenEnabled() {
            return !enabled || (publicBaseUrl != null && !publicBaseUrl.isBlank());
        }

        public Tasks getTasks() {
            return tasks;
        }

        public void setTasks(Tasks tasks) {
            this.tasks = tasks;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getPublicBaseUrl() {
            return publicBaseUrl;
        }

        public void setPublicBaseUrl(String publicBaseUrl) {
            this.publicBaseUrl = publicBaseUrl;
        }

        /** Non-blocking {@code message/send} runs, kept in the runtime's database ({@code a2a_tasks}). */
        public static class Tasks {

            /** Tasks one runtime instance executes at once; further submissions get a retryable error. */
            @jakarta.validation.constraints.Min(1)
            private int maxActive = 32;

            /** How long a finished task stays retrievable through {@code tasks/get}. */
            @NotNull
            private Duration retention = Duration.ofHours(1);

            /** Heartbeat and cancel-request check of this instance's running tasks. */
            @NotNull
            private Duration pollInterval = Duration.ofSeconds(1);

            /** A task whose instance sent no heartbeat for this long is failed (the instance died). */
            @NotNull
            private Duration leaseTimeout = Duration.ofSeconds(30);

            /** How long {@code tasks/cancel} waits for the run to stop before answering "stopping". */
            @NotNull
            private Duration cancelWait = Duration.ofSeconds(3);

            /** A cancelled run still going after this long is reported canceled anyway (it can call no tool). */
            @NotNull
            private Duration cancelTimeout = Duration.ofSeconds(30);

            /** On shutdown, how long running tasks may finish; keep below spring.lifecycle.timeout-per-shutdown-phase. */
            @NotNull
            private Duration shutdownGrace = Duration.ofSeconds(45);

            @AssertTrue(message = "a2a.tasks durations must be positive")
            public boolean isDurationsPositive() {
                for (Duration d : new Duration[]{retention, pollInterval, leaseTimeout, cancelWait, cancelTimeout,
                        shutdownGrace}) {
                    if (d != null && !d.isPositive()) {
                        return false;
                    }
                }
                return true;
            }

            @AssertTrue(message = "a2a.tasks.lease-timeout must be at least three a2a.tasks.poll-interval")
            public boolean isLeaseLongerThanPoll() {
                return leaseTimeout == null || pollInterval == null || leaseTimeout.compareTo(pollInterval.multipliedBy(3)) >= 0;
            }

            public int getMaxActive() {
                return maxActive;
            }

            public void setMaxActive(int maxActive) {
                this.maxActive = maxActive;
            }

            public Duration getRetention() {
                return retention;
            }

            public void setRetention(Duration retention) {
                this.retention = retention;
            }

            public Duration getPollInterval() {
                return pollInterval;
            }

            public void setPollInterval(Duration pollInterval) {
                this.pollInterval = pollInterval;
            }

            public Duration getLeaseTimeout() {
                return leaseTimeout;
            }

            public void setLeaseTimeout(Duration leaseTimeout) {
                this.leaseTimeout = leaseTimeout;
            }

            public Duration getCancelWait() {
                return cancelWait;
            }

            public void setCancelWait(Duration cancelWait) {
                this.cancelWait = cancelWait;
            }

            public Duration getCancelTimeout() {
                return cancelTimeout;
            }

            public void setCancelTimeout(Duration cancelTimeout) {
                this.cancelTimeout = cancelTimeout;
            }

            public Duration getShutdownGrace() {
                return shutdownGrace;
            }

            public void setShutdownGrace(Duration shutdownGrace) {
                this.shutdownGrace = shutdownGrace;
            }
        }
    }
}
