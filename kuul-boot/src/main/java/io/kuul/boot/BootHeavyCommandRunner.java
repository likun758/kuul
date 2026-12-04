package io.kuul.boot;

import io.kuul.channel.CliChannel;
import io.kuul.cli.HeavyCommandRunner;
import io.kuul.core.agent.AgentService;
import io.kuul.core.model.UserId;
import io.kuul.governance.config.ConfigException;
import io.kuul.governance.profile.ProfileRegistry;
import java.io.PrintWriter;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The boot side of heavy commands: starts {@link KuulApplication} for the command and runs it.
 * Registered through {@code META-INF/services}, so only {@code kuul.jar} has it. For {@code chat}
 * the console log is switched off: stdout carries only the replies, the JSON log still goes to
 * {@code logs/app/}.
 */
public final class BootHeavyCommandRunner implements HeavyCommandRunner {

    /** CLI user when the OS user name is not a valid user id. */
    static final String FALLBACK_USER = "cli-user";

    @Override
    public int run(Invocation invocation) {
        if ("serve".equals(invocation.name())) {
            return serve(invocation);
        }
        ConfigurableApplicationContext ctx;
        try {
            ctx =
                    new SpringApplicationBuilder(KuulApplication.class)
                            .web(WebApplicationType.NONE)
                            .bannerMode(Banner.Mode.OFF)
                            .logStartupInfo(false)
                            .properties(
                                    "kuul.workspace=" + invocation.workspace(),
                                    "logging.threshold.console=OFF")
                            .run();
        } catch (RuntimeException e) {
            invocation.err().println("kuul: " + startupProblem(e));
            invocation.err().flush();
            return 2;
        }
        try (ctx) {
            return switch (invocation.name()) {
                case "chat" -> chat(ctx, invocation);
                case "status" -> Inspect.status(ctx, invocation.out());
                case "provider list" -> Inspect.providers(ctx, invocation.out());
                case "tool list" -> Inspect.tools(ctx, invocation);
                default -> {
                    invocation.err().println("kuul: unknown command " + invocation.name());
                    yield 2;
                }
            };
        }
    }

    /** Runs the HTTP(S) service until the process is stopped. */
    private static int serve(Invocation invocation) {
        String port = invocation.options().get("port");
        ConfigurableApplicationContext ctx;
        try {
            ctx =
                    KuulServer.start(
                            invocation.workspace(),
                            port == null ? null : Integer.valueOf(port),
                            java.util.Map.of());
        } catch (RuntimeException e) {
            invocation.err().println("kuul: " + startupProblem(e));
            invocation.err().flush();
            return 2;
        }
        java.util.concurrent.CountDownLatch stopped = new java.util.concurrent.CountDownLatch(1);
        ctx.addApplicationListener(
                (org.springframework.context.ApplicationListener<
                                org.springframework.context.event.ContextClosedEvent>)
                        e -> stopped.countDown());
        ctx.registerShutdownHook();
        boolean https = ctx.getEnvironment().containsProperty("server.ssl.bundle");
        invocation
                .out()
                .println(
                        "kuul serving on "
                                + (https ? "https" : "http")
                                + "://localhost:"
                                + KuulServer.port(ctx)
                                + "/api/v1 (Ctrl-C to stop)");
        invocation.out().flush();
        try {
            stopped.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ctx.close();
        }
        return 0;
    }

    private static int chat(ConfigurableApplicationContext ctx, Invocation invocation) {
        PrintWriter err = invocation.err();
        for (ConfigException e : ctx.getBean(ProfileRegistry.class).errors()) {
            err.println("kuul: profile not loaded — " + e.getMessage());
        }
        err.flush();
        CliChannel channel =
                new CliChannel(
                        ctx.getBean(AgentService.class),
                        invocation.options().getOrDefault("profile", "default"),
                        cliUser(),
                        invocation.in(),
                        invocation.out(),
                        err);
        String message = invocation.options().get("message");
        return message == null ? channel.interactive() : channel.runOnce(message);
    }

    /** The OS user, as both end user and audit actor. */
    static UserId cliUser() {
        String name = System.getProperty("user.name");
        if (name == null) {
            return UserId.of(FALLBACK_USER);
        }
        try {
            return UserId.of(name);
        } catch (IllegalArgumentException e) {
            return UserId.of(FALLBACK_USER);
        }
    }

    /** The configuration error behind a failed start, or the deepest message. */
    private static String startupProblem(Throwable e) {
        Throwable deepest = e;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConfigException) {
                return t.getMessage();
            }
            deepest = t;
        }
        return deepest.getMessage() == null
                ? deepest.getClass().getSimpleName()
                : deepest.getMessage();
    }
}
