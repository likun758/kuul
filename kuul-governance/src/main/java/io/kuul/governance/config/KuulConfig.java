package io.kuul.governance.config;

import io.kuul.core.model.SandboxPolicy;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Parsed and secret-resolved {@code .kuul/kuul.yaml}.
 *
 * @param providers name → provider, in file order
 * @param sandbox global sandbox (upper bound for every profile)
 * @param server HTTP server settings
 * @param session session settings
 * @param agent agent loop limits
 */
public record KuulConfig(
        Map<String, ProviderConfig> providers,
        SandboxPolicy sandbox,
        Server server,
        Session session,
        Agent agent) {

    public KuulConfig {
        // keep file order: provider names are listed as declared
        providers =
                Collections.unmodifiableMap(
                        new LinkedHashMap<>(Objects.requireNonNull(providers, "providers")));
        sandbox = sandbox == null ? SandboxPolicy.none() : sandbox;
        server = server == null ? Server.defaults() : server;
        session = session == null ? Session.defaults() : session;
        agent = agent == null ? Agent.defaults() : agent;
    }

    /**
     * One named provider. {@link #toString()} never shows the API key.
     *
     * @param name name used by profiles
     * @param type protocol; only {@code openai-compatible} in the core phase
     * @param baseUrl endpoint
     * @param apiKey resolved key, or {@code null} for unauthenticated local servers
     * @param model model name
     * @param timeout request timeout
     */
    public record ProviderConfig(
            String name,
            String type,
            String baseUrl,
            String apiKey,
            String model,
            Duration timeout) {

        public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

        public ProviderConfig {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(baseUrl, "baseUrl");
            Objects.requireNonNull(model, "model");
            timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
        }

        @Override
        public String toString() {
            return "ProviderConfig[name="
                    + name
                    + ", type="
                    + type
                    + ", baseUrl="
                    + baseUrl
                    + ", apiKey="
                    + (apiKey == null ? "none" : "***")
                    + ", model="
                    + model
                    + ", timeout="
                    + timeout
                    + "]";
        }
    }

    /**
     * HTTP server. {@code corsAllowedOrigins} are exact origins ({@code scheme://host[:port]});
     * empty means CORS is off.
     */
    public record Server(int port, Tls tls, List<String> corsAllowedOrigins) {
        public static final int DEFAULT_PORT = 8080;

        public Server {
            tls = tls == null ? Tls.disabled() : tls;
            corsAllowedOrigins =
                    corsAllowedOrigins == null ? List.of() : List.copyOf(corsAllowedOrigins);
        }

        public static Server defaults() {
            return new Server(DEFAULT_PORT, Tls.disabled(), List.of());
        }
    }

    /** Optional built-in TLS: PEM {@code cert} + {@code key}, or {@code keystore} + password. */
    public record Tls(
            boolean enabled, String cert, String key, String keystore, String keystorePassword) {

        public static Tls disabled() {
            return new Tls(false, null, null, null, null);
        }

        @Override
        public String toString() {
            return "Tls[enabled="
                    + enabled
                    + ", cert="
                    + cert
                    + ", key="
                    + key
                    + ", keystore="
                    + keystore
                    + ", keystorePassword="
                    + (keystorePassword == null ? "none" : "***")
                    + "]";
        }
    }

    /** Session settings. */
    public record Session(Duration idleTimeout) {
        public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofMinutes(30);

        public Session {
            idleTimeout = idleTimeout == null ? DEFAULT_IDLE_TIMEOUT : idleTimeout;
        }

        public static Session defaults() {
            return new Session(null);
        }
    }

    /** Agent limits. */
    public record Agent(Duration deadline, Duration toolTimeout) {
        public static final Duration DEFAULT_DEADLINE = Duration.ofSeconds(60);
        public static final Duration DEFAULT_TOOL_TIMEOUT = Duration.ofSeconds(30);

        public Agent {
            deadline = deadline == null ? DEFAULT_DEADLINE : deadline;
            toolTimeout = toolTimeout == null ? DEFAULT_TOOL_TIMEOUT : toolTimeout;
        }

        public static Agent defaults() {
            return new Agent(null, null);
        }
    }
}
