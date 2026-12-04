package io.kuul.boot;

import io.kuul.cli.HeavyCommandRunner;
import io.kuul.core.model.Profile;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.PolicyGuard;
import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.KuulConfig;
import io.kuul.governance.profile.ProfileRegistry;
import io.kuul.tool.ToolRegistryImpl;
import io.kuul.web.HealthService;
import io.kuul.web.SystemInfo;
import java.io.PrintWriter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.ConfigurableApplicationContext;

/** {@code status}, {@code provider list}, {@code tool list}: read-only views of a running kuul. */
final class Inspect {

    private Inspect() {}

    static int status(ConfigurableApplicationContext ctx, PrintWriter out) {
        Workspace ws = ctx.getBean(Workspace.class);
        ProfileRegistry profiles = ctx.getBean(ProfileRegistry.class);
        HealthService.Health health = ctx.getBean(HealthService.class).check();
        out.println("workspace:  " + ws.root());
        out.println("database:   " + health.database() + " (" + ws.databaseFile() + ")");
        out.println(
                "profiles:   "
                        + profiles.names().size()
                        + " loaded "
                        + profiles.names().stream().sorted().toList());
        for (ConfigException e : profiles.errors()) {
            out.println("            invalid: " + e.getMessage());
        }
        out.println("providers:  " + health.providers());
        waitForMcp(ctx);
        out.println("mcp:        " + ctx.getBean(SystemInfo.class).mcpServers().get());
        out.flush();
        return health.up() ? 0 : 1;
    }

    static int providers(ConfigurableApplicationContext ctx, PrintWriter out) {
        KuulConfig config = ctx.getBean(KuulConfig.class);
        Map<String, String> status = ctx.getBean(HealthService.class).check().providers();
        out.printf("%-16s %-18s %-28s %-6s %s%n", "NAME", "TYPE", "MODEL", "STATUS", "BASE URL");
        for (KuulConfig.ProviderConfig p : config.providers().values()) {
            out.printf(
                    "%-16s %-18s %-28s %-6s %s%n",
                    p.name(), p.type(), p.model(), status.getOrDefault(p.name(), "?"), p.baseUrl());
        }
        out.flush();
        return 0;
    }

    static int tools(ConfigurableApplicationContext ctx, HeavyCommandRunner.Invocation inv) {
        waitForMcp(ctx);
        List<ToolSpec> all = ctx.getBean(ToolRegistryImpl.class).all();
        String profileName = inv.options().get("profile");
        if (profileName != null) {
            Profile profile = ctx.getBean(ProfileRegistry.class).find(profileName).orElse(null);
            if (profile == null) {
                inv.err().println("kuul: no valid profile named " + profileName);
                inv.err().flush();
                return 1;
            }
            PolicyGuard policy = ctx.getBean(PolicyGuard.class);
            all = all.stream().filter(t -> policy.check(profile, t).allowed()).toList();
        }
        PrintWriter out = inv.out();
        out.printf("%-36s %-5s %-8s %s%n", "NAME", "RISK", "SOURCE", "DESCRIPTION");
        for (ToolSpec t : all) {
            String d = t.description().replaceAll("\\s+", " ");
            out.printf(
                    "%-36s %-5s %-8s %s%n",
                    t.name(),
                    t.risk(),
                    t.source().name().toLowerCase(Locale.ROOT),
                    d.length() > 60 ? d.substring(0, 57) + "..." : d);
        }
        out.flush();
        return 0;
    }

    /** Give configured MCP servers a moment to connect, so their tools show up. */
    private static void waitForMcp(ConfigurableApplicationContext ctx) {
        SystemInfo info = ctx.getBean(SystemInfo.class);
        long end = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < end && info.mcpServers().get().containsValue("RECONNECTING")) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
