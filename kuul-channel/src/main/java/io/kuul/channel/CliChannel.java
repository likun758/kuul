package io.kuul.channel;

import io.kuul.core.agent.AgentException;
import io.kuul.core.agent.AgentService;
import io.kuul.core.model.AgentRequest;
import io.kuul.core.model.AgentResponse;
import io.kuul.core.model.Channel;
import io.kuul.core.model.UserId;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;

/**
 * Terminal channel: an interactive loop ({@code /quit} or end of input exits) or one message with
 * {@code --message}. Replies go to stdout, errors to stderr as {@code kuul: <what>}. The CLI user
 * is both the end user and the audit actor.
 */
public final class CliChannel {

    /** Typed on its own line, ends the interactive loop. */
    public static final String QUIT = "/quit";

    private final AgentService agent;
    private final String profile;
    private final UserId user;
    private final BufferedReader in;
    private final PrintWriter out;
    private final PrintWriter err;

    public CliChannel(
            AgentService agent,
            String profile,
            UserId user,
            BufferedReader in,
            PrintWriter out,
            PrintWriter err) {
        this.agent = agent;
        this.profile = profile;
        this.user = user;
        this.in = in;
        this.out = out;
        this.err = err;
    }

    /** Sends one message and prints the reply. Returns the exit code (0 ok, 1 failed). */
    public int runOnce(String message) {
        return send(message) ? 0 : 1;
    }

    /** Reads messages until {@code /quit} or end of input. */
    public int interactive() {
        out.println("kuul chat (profile " + profile + "). Type " + QUIT + " to exit.");
        try {
            String line;
            while ((line = in.readLine()) != null) {
                String message = line.strip();
                if (QUIT.equals(message)) {
                    break;
                }
                if (!message.isEmpty()) {
                    send(message);
                }
            }
            return 0;
        } catch (IOException e) {
            err.println("kuul: cannot read input — " + e.getMessage());
            return 1;
        } finally {
            out.flush();
        }
    }

    private boolean send(String message) {
        AgentResponse response;
        try {
            response =
                    agent.process(
                            new AgentRequest(
                                    profile, null, Channel.CLI, user, user.value(), message));
        } catch (AgentException e) {
            err.println("kuul: " + e.getMessage());
            err.flush();
            return false;
        } catch (RuntimeException e) {
            // the chat loop must survive anything; details are in the application log
            err.println("kuul: unexpected error (" + e.getClass().getSimpleName() + ")");
            err.flush();
            return false;
        }
        if (response.stopReason() == AgentResponse.StopReason.PROVIDER_ERROR) {
            err.println("kuul: " + response.content());
            err.flush();
            return false;
        }
        out.println(response.content());
        out.flush();
        return true;
    }
}
