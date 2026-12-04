package io.kuul.boot;

import io.kuul.governance.config.ConfigLoader;
import io.kuul.governance.config.KuulConfig;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** Starts kuul with the HTTP (or, with {@code server.tls}, HTTPS) listener. */
public final class KuulServer {

    private KuulServer() {}

    /**
     * @param workspace the workspace directory
     * @param port listen port; {@code null} for kuul.yaml's {@code server.port}, 0 for a free one
     * @param extra additional Spring properties (e.g. logging)
     */
    public static ConfigurableApplicationContext start(
            Path workspace, Integer port, Map<String, String> extra) {
        Path root = workspace.toAbsolutePath().normalize();
        KuulConfig config = new ConfigLoader().load(root.resolve("kuul.yaml"));
        List<String> props = new ArrayList<>();
        props.add("kuul.workspace=" + root);
        props.add("server.port=" + (port == null ? config.server().port() : port));
        TlsConfigurer.properties(config.server().tls(), root)
                .forEach((k, v) -> props.add(k + "=" + v));
        extra.forEach((k, v) -> props.add(k + "=" + v));
        return new SpringApplicationBuilder(KuulApplication.class)
                .web(WebApplicationType.SERVLET)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .properties(props.toArray(String[]::new))
                .run();
    }

    /** The port the listener is bound to. */
    public static int port(ConfigurableApplicationContext ctx) {
        return ctx.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }
}
