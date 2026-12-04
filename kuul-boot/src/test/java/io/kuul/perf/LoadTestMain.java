package io.kuul.perf;

import com.sun.net.httpserver.HttpServer;
import io.kuul.boot.KuulServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * Load test for SC-002 / SC-003 (research R10). Not part of CI. Runs the real HTTP service against
 * a stand-in model that always takes 50 ms, and measures:
 *
 * <ol>
 *   <li>session creation P50 / P99 (target P99 &lt; 200 ms);
 *   <li>internal overhead per message: end-to-end time minus the 50 ms model time (target &lt; 50
 *       ms);
 *   <li>100 concurrent sessions, each sending messages, across 10 profiles (target: no errors);
 *   <li>optionally a soak: 10 profiles under steady load for {@code --soak-minutes} (target 4 h).
 * </ol>
 *
 * Usage: {@code LoadTestMain [--soak-minutes N] [--report path]}.
 */
public final class LoadTestMain {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String KEY = "load-test-key";
    private static final Duration MODEL_LATENCY = Duration.ofMillis(50);
    private static final int PROFILES = 10;

    private LoadTestMain() {}

    public static void main(String[] args) throws Exception {
        int soakMinutes = 0;
        Path report = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--soak-minutes" -> soakMinutes = Integer.parseInt(args[++i]);
                case "--report" -> report = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        HttpServer model = fakeModel();
        Path ws = workspace(model.getAddress().getPort());
        ConfigurableApplicationContext ctx =
                KuulServer.start(
                        ws,
                        0,
                        Map.of(
                                "KUUL_API_KEYS", KEY,
                                "logging.threshold.console", "OFF",
                                "logging.level.root", "WARN"));
        String base = "http://localhost:" + KuulServer.port(ctx) + "/api/v1";
        HttpClient http =
                HttpClient.newBuilder()
                        .executor(Executors.newVirtualThreadPerTaskExecutor())
                        .build();
        StringBuilder out = new StringBuilder();
        try {
            warmUp(http, base);
            out.append(sessionCreation(http, base, 500));
            out.append(overhead(http, base, 200));
            out.append(concurrentSessions(http, base, 100, 5));
            if (soakMinutes > 0) {
                out.append(soak(http, base, soakMinutes));
            }
        } finally {
            ctx.close();
            model.stop(0);
        }
        System.out.println(out);
        if (report != null) {
            Files.writeString(report, out.toString());
        }
    }

    // ── scenarios ────────────────────────────────────────────────────────

    private static String sessionCreation(HttpClient http, String base, int n) throws Exception {
        List<Long> ms = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            long t = System.nanoTime();
            send(http, base, "POST", "/sessions", body("p" + (i % PROFILES), "u" + i));
            ms.add((System.nanoTime() - t) / 1_000_000);
        }
        return row("Session creation (" + n + " sequential)", ms, 200, "P99");
    }

    private static String overhead(HttpClient http, String base, int n) throws Exception {
        String id = id(send(http, base, "POST", "/sessions", body("p0", "overhead")));
        List<Long> ms = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            long t = System.nanoTime();
            send(http, base, "POST", "/sessions/" + id + "/messages", "{\"message\":\"ping\"}");
            ms.add((System.nanoTime() - t) / 1_000_000 - MODEL_LATENCY.toMillis());
        }
        return row(
                "Internal overhead per message (" + n + " sequential, end-to-end − 50 ms)",
                ms,
                50,
                "P99");
    }

    private static String concurrentSessions(
            HttpClient http, String base, int sessions, int messagesEach) throws Exception {
        ConcurrentLinkedQueue<Long> ms = new ConcurrentLinkedQueue<>();
        AtomicInteger errors = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        long start = System.nanoTime();
        for (int s = 0; s < sessions; s++) {
            int n = s;
            threads.add(
                    Thread.ofVirtual()
                            .start(() -> {
                                try {
                                    String id =
                                            id(
                                                    send(
                                                            http,
                                                            base,
                                                            "POST",
                                                            "/sessions",
                                                            body("p" + (n % PROFILES), "c" + n)));
                                    for (int m = 0; m < messagesEach; m++) {
                                        long t = System.nanoTime();
                                        send(
                                                http,
                                                base,
                                                "POST",
                                                "/sessions/" + id + "/messages",
                                                "{\"message\":\"hello\"}");
                                        ms.add((System.nanoTime() - t) / 1_000_000);
                                    }
                                } catch (Exception e) {
                                    errors.incrementAndGet();
                                }
                            }));
        }
        for (Thread t : threads) {
            t.join();
        }
        long wallMs = (System.nanoTime() - start) / 1_000_000;
        List<Long> list = new ArrayList<>(ms);
        return row(
                        sessions
                                + " concurrent sessions × "
                                + messagesEach
                                + " messages, "
                                + PROFILES
                                + " profiles (wall "
                                + wallMs
                                + " ms, errors "
                                + errors.get()
                                + ")",
                        list,
                        -1,
                        "")
                + (errors.get() == 0 ? "" : "  **errors: " + errors.get() + "**\n");
    }

    private static String soak(HttpClient http, String base, int minutes) throws Exception {
        Instant end = Instant.now().plus(Duration.ofMinutes(minutes));
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int p = 0; p < PROFILES; p++) {
            int profile = p;
            threads.add(
                    Thread.ofVirtual()
                            .start(() -> {
                                try {
                                    String id =
                                            id(
                                                    send(
                                                            http,
                                                            base,
                                                            "POST",
                                                            "/sessions",
                                                            body("p" + profile, "soak" + profile)));
                                    while (Instant.now().isBefore(end)) {
                                        send(
                                                http,
                                                base,
                                                "POST",
                                                "/sessions/" + id + "/messages",
                                                "{\"message\":\"tick\"}");
                                        ok.incrementAndGet();
                                    }
                                } catch (Exception e) {
                                    errors.incrementAndGet();
                                }
                            }));
        }
        for (Thread t : threads) {
            t.join();
        }
        return "| Soak: "
                + PROFILES
                + " profiles for "
                + minutes
                + " min | "
                + ok.get()
                + " messages | errors "
                + errors.get()
                + " | target 4 h, no crash | "
                + (errors.get() == 0 ? "✅ for the time run" : "❌")
                + " |\n";
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private static void warmUp(HttpClient http, String base) throws Exception {
        for (int i = 0; i < 50; i++) {
            String id = id(send(http, base, "POST", "/sessions", body("p0", "warm" + i)));
            send(http, base, "POST", "/sessions/" + id + "/messages", "{\"message\":\"hi\"}");
        }
    }

    private static String row(String what, List<Long> ms, long target, String measure) {
        Collections.sort(ms);
        long p50 = pct(ms, 50);
        long p99 = pct(ms, 99);
        long max = ms.isEmpty() ? 0 : ms.get(ms.size() - 1);
        String verdict;
        if (target < 0) {
            verdict = "—";
        } else {
            long measured = "P99".equals(measure) ? p99 : p50;
            verdict = (measured < target ? "✅ " : "❌ ") + measure + " < " + target + " ms";
        }
        return "| "
                + what
                + " | P50 "
                + p50
                + " ms | P99 "
                + p99
                + " ms | max "
                + max
                + " ms | "
                + verdict
                + " |\n";
    }

    private static long pct(List<Long> sorted, int p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int i = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(i, sorted.size() - 1)));
    }

    private static String body(String profile, String user) {
        return "{\"profile\":\"" + profile + "\",\"userId\":\"" + user + "\"}";
    }

    private static String id(String json) {
        return JSON.readTree(json).path("sessionId").asString();
    }

    private static String send(
            HttpClient http, String base, String method, String path, String body)
            throws Exception {
        HttpResponse<String> r =
                http.send(
                        HttpRequest.newBuilder(URI.create(base + path))
                                .header("Authorization", "Bearer " + KEY)
                                .header("Content-Type", "application/json")
                                .method(method, HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() >= 300) {
            throw new IllegalStateException(method + " " + path + " → " + r.statusCode());
        }
        return r.body();
    }

    /** A chat-completions endpoint that answers after 50 ms, on virtual threads. */
    private static HttpServer fakeModel() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        byte[] answer =
                """
                {"id":"c","object":"chat.completion","created":1700000000,"model":"stand-in",
                 "choices":[{"index":0,"message":{"role":"assistant","content":"pong"},
                 "finish_reason":"stop"}],
                 "usage":{"prompt_tokens":10,"completion_tokens":2,"total_tokens":12}}
                """
                        .getBytes(StandardCharsets.UTF_8);
        server.createContext(
                "/llm/chat/completions",
                exchange -> {
                    exchange.getRequestBody().readAllBytes();
                    try {
                        Thread.sleep(MODEL_LATENCY);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, answer.length);
                    try (OutputStream o = exchange.getResponseBody()) {
                        o.write(answer);
                    }
                });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        return server;
    }

    private static Path workspace(int modelPort) throws Exception {
        Path ws = Files.createTempDirectory("kuul-load").resolve(".kuul");
        Files.createDirectories(ws.resolve("profiles"));
        Files.writeString(ws.resolve("SOUL.md"), "You are kuul.");
        Files.writeString(
                ws.resolve("kuul.yaml"),
                "providers:\n  stand-in:\n    type: openai-compatible\n"
                        + "    base_url: http://localhost:"
                        + modelPort
                        + "/llm\n"
                        + "    model: stand-in\n");
        for (int p = 0; p < PROFILES; p++) {
            Files.writeString(
                    ws.resolve("profiles/p" + p + ".yaml"),
                    "name: p"
                            + p
                            + "\nprovider: { name: stand-in }\nchannels: [rest]\n"
                            + "bootstrap: [SOUL.md]\n");
        }
        return ws;
    }
}
