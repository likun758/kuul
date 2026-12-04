package io.kuul.boot;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import io.kuul.cli.KuulCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entry point of {@code kuul.jar}. Light commands run without Spring; heavy commands (chat, serve,
 * gateway, ...) will start {@link KuulApplication}.
 */
public final class KuulMain {

    private KuulMain() {}

    public static void main(String[] args) {
        quietLibraryLogging();
        System.exit(KuulCommand.execute(args));
    }

    /**
     * Until Spring configures logging, Logback's default would print every library INFO line (e.g.
     * Flyway migrating on {@code kuul init}) into the user's terminal. Light commands show only
     * their own output and warnings; heavy commands get Spring's logging, which resets this.
     */
    private static void quietLibraryLogging() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.WARN);
        }
    }
}
