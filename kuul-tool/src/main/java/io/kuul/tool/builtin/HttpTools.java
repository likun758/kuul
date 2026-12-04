package io.kuul.tool.builtin;

import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolResult;
import io.kuul.core.tool.ToolContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * HTTP tools on the JDK client. Redirects are never followed automatically: the host check in
 * {@code SandboxCheckerImpl} covers the requested URL only, so in US-2 a redirect is reported, not
 * followed (US-4 follows each hop after {@code checkRedirect}).
 */
public final class HttpTools {

    /** Default {@code max_response_bytes}. */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 1024 * 1024;

    private static final String TRUNCATED = "\n…(truncated)";

    private final SandboxPolicy global;
    private final HttpClient client =
            HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

    /** {@code global}: the {@code sandbox} section of kuul.yaml (response size limit). */
    public HttpTools(SandboxPolicy global) {
        this.global = global == null ? SandboxPolicy.none() : global;
    }

    @Tool(
            name = "http_get",
            description =
                    "Fetch a URL with HTTP GET and return the status and body. Only hosts allowed"
                            + " by the sandbox can be reached; redirects are not followed.")
    public ToolResult httpGet(
            @ToolParam(description = "absolute http or https URL") String url, ToolContext ctx) {
        HttpRequest request =
                HttpRequest.newBuilder(URI.create(url))
                        .GET()
                        .timeout(Duration.ofSeconds(20))
                        .header("User-Agent", "kuul")
                        .build();
        HttpResponse<InputStream> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            return ToolResult.error("request to " + url + " failed: " + e.getMessage(), true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.error("interrupted", false);
        }
        int status = response.statusCode();
        String body;
        try (InputStream in = response.body()) {
            body = read(in, maxResponseBytes(ctx));
        } catch (IOException e) {
            return ToolResult.error("reading " + url + " failed: " + e.getMessage(), true);
        }
        if (status >= 300 && status < 400) {
            String location = response.headers().firstValue("Location").orElse("(none)");
            return ToolResult.error(
                    "HTTP " + status + ": redirect to " + location + " not followed", false);
        }
        if (status >= 400) {
            return ToolResult.error(
                    "HTTP " + status + " from " + url + "\n" + body,
                    status >= 500 || status == 429);
        }
        return ToolResult.ok("HTTP " + status + "\n" + body);
    }

    private static String read(InputStream in, long max) throws IOException {
        int limit = (int) Math.min(max, Integer.MAX_VALUE - 1);
        byte[] bytes = in.readNBytes(limit + 1);
        if (bytes.length > limit) {
            return new String(bytes, 0, limit, StandardCharsets.UTF_8) + TRUNCATED;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private long maxResponseBytes(ToolContext ctx) {
        long max = DEFAULT_MAX_RESPONSE_BYTES;
        if (global.http() != null && global.http().maxResponseBytes() != null) {
            max = global.http().maxResponseBytes();
        }
        SandboxPolicy.Http narrowed = ctx.profile().policy().http();
        if (narrowed != null && narrowed.maxResponseBytes() != null) {
            max = Math.min(max, narrowed.maxResponseBytes());
        }
        return max;
    }
}
