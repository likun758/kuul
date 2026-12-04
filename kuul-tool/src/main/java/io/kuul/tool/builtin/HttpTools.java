package io.kuul.tool.builtin;

import io.kuul.core.model.SandboxPolicy;
import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.SandboxChecker;
import io.kuul.core.tool.SandboxDecision;
import io.kuul.core.tool.ToolContext;
import io.kuul.tool.KuulRisk;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP tools on the JDK client. Redirects are never followed by the client: this class follows them
 * by hand, at most {@code max_redirects} hops, and asks {@link SandboxChecker#checkRedirect} before
 * every hop. It holds no whitelist logic of its own (constitution V).
 */
public final class HttpTools {

    /** Default {@code max_response_bytes}. */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 1024 * 1024;

    /** Default {@code max_redirects}. */
    public static final int DEFAULT_MAX_REDIRECTS = 5;

    private static final String TRUNCATED = "\n…(truncated)";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ToolSpec GET_SPEC = spec("http_get", ToolSpec.Risk.LOW);
    private static final ToolSpec POST_SPEC = spec("http_post", ToolSpec.Risk.HIGH);

    private final SandboxPolicy global;
    private final SandboxChecker sandbox;
    private final HttpClient client =
            HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

    /**
     * @param global the {@code sandbox} section of kuul.yaml (size and redirect limits)
     * @param sandbox checks every redirect hop
     */
    public HttpTools(SandboxPolicy global, SandboxChecker sandbox) {
        this.global = global == null ? SandboxPolicy.none() : global;
        this.sandbox = sandbox;
    }

    @Tool(
            name = "http_get",
            description =
                    "Fetch a URL with HTTP GET and return the status and body. Only hosts allowed"
                            + " by the sandbox can be reached, including after redirects.")
    public ToolResult httpGet(
            @ToolParam(description = "absolute http or https URL") String url, ToolContext ctx) {
        return send(GET_SPEC, URI.create(url), null, null, ctx);
    }

    @Tool(
            name = "http_post",
            description =
                    "Send an HTTP POST with a text body (JSON by default) and return the status and"
                            + " body. Only hosts allowed by the sandbox can be reached.")
    @KuulRisk(ToolSpec.Risk.HIGH)
    public ToolResult httpPost(
            @ToolParam(description = "absolute http or https URL") String url,
            @ToolParam(description = "request body") String body,
            @ToolParam(description = "content type, default application/json", required = false)
                    String contentType,
            ToolContext ctx) {
        return send(
                POST_SPEC,
                URI.create(url),
                body == null ? "" : body,
                contentType == null || contentType.isBlank() ? "application/json" : contentType,
                ctx);
    }

    private ToolResult send(
            ToolSpec spec, URI start, String body, String contentType, ToolContext ctx) {
        int maxRedirects = maxRedirects(ctx);
        URI current = start;
        String method = body == null ? "GET" : "POST";
        for (int hop = 0; ; hop++) {
            HttpRequest.Builder rb =
                    HttpRequest.newBuilder(current)
                            .timeout(Duration.ofSeconds(20))
                            .header("User-Agent", "kuul");
            if ("POST".equals(method)) {
                rb.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .header("Content-Type", contentType);
            } else {
                rb.GET();
            }
            HttpResponse<InputStream> response;
            try {
                response = client.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
            } catch (IOException e) {
                return ToolResult.error(
                        "request to " + current + " failed: " + e.getMessage(),
                        safeToRetry(method, e));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ToolResult.error("interrupted", false);
            }
            int status = response.statusCode();
            String text;
            try (InputStream in = response.body()) {
                text = read(in, maxResponseBytes(ctx));
            } catch (IOException e) {
                return ToolResult.error(
                        "reading " + current + " failed: " + e.getMessage(), "GET".equals(method));
            }
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("Location").orElse(null);
                if (location == null) {
                    return ToolResult.error("HTTP " + status + " without a Location header", false);
                }
                if (hop >= maxRedirects) {
                    return ToolResult.error(
                            "stopped after " + maxRedirects + " redirects (max_redirects)", false);
                }
                URI next = current.resolve(location);
                SandboxDecision decision = sandbox.checkRedirect(ctx.profile(), spec, next);
                if (decision == null || !decision.allowed()) {
                    return ToolResult.failure(
                            ToolResult.Status.DENIED,
                            "redirect to "
                                    + next
                                    + " denied: "
                                    + (decision == null ? "sandbox" : decision.reason()));
                }
                // 303, and 301/302 after a POST, continue as GET (RFC 9110 practice)
                if (status == 303 || ("POST".equals(method) && (status == 301 || status == 302))) {
                    method = "GET";
                }
                current = next;
                continue;
            }
            if (status >= 400) {
                return ToolResult.error(
                        "HTTP " + status + " from " + current + "\n" + text,
                        status == 429 || (status >= 500 && "GET".equals(method)));
            }
            return ToolResult.ok("HTTP " + status + "\n" + text);
        }
    }

    /**
     * A failed request may be retried when it is a GET, or when it never reached the server
     * (connection refused); a POST that may have arrived is not resent (no duplicate side effects).
     */
    private static boolean safeToRetry(String method, IOException e) {
        return "GET".equals(method) || e instanceof java.net.ConnectException;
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

    private int maxRedirects(ToolContext ctx) {
        int max = DEFAULT_MAX_REDIRECTS;
        if (global.http() != null && global.http().maxRedirects() != null) {
            max = global.http().maxRedirects();
        }
        SandboxPolicy.Http narrowed = ctx.profile().policy().http();
        if (narrowed != null && narrowed.maxRedirects() != null) {
            max = Math.min(max, narrowed.maxRedirects());
        }
        return max;
    }

    private static ToolSpec spec(String name, ToolSpec.Risk risk) {
        return new ToolSpec(
                name, name, JSON.readTree("{\"type\":\"object\"}"), risk, ToolSpec.Source.BUILTIN);
    }
}
