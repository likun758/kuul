package io.kuul.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.KuulConfig;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;

class TlsStartupTest {

    private static final String PASSWORD = "changeit-test";

    @TempDir Path tmp;

    /** A self-signed PKCS12 keystore made with the JDK's keytool (no key files in the repo). */
    private Path keystore() throws Exception {
        Path store = tmp.resolve("server.p12");
        Process p =
                new ProcessBuilder(
                                Path.of(System.getProperty("java.home"), "bin", "keytool")
                                        .toString(),
                                "-genkeypair",
                                "-alias",
                                "kuul",
                                "-keyalg",
                                "RSA",
                                "-keysize",
                                "2048",
                                "-validity",
                                "2",
                                "-dname",
                                "CN=localhost",
                                "-ext",
                                "SAN=dns:localhost,ip:127.0.0.1",
                                "-storetype",
                                "PKCS12",
                                "-keystore",
                                store.toString(),
                                "-storepass",
                                PASSWORD,
                                "-keypass",
                                PASSWORD)
                        .redirectErrorStream(true)
                        .start();
        p.getInputStream().readAllBytes();
        assertThat(p.waitFor()).isZero();
        return store;
    }

    private Path workspace(String tls) throws Exception {
        Path ws = Files.createDirectories(tmp.resolve("demo/.kuul"));
        Files.writeString(ws.resolve("tls.password"), PASSWORD + "\n");
        Files.writeString(
                ws.resolve("kuul.yaml"),
                """
                providers:
                  local: { type: openai-compatible, base_url: http://localhost:1, model: m }
                server:
                  tls:
                %s
                """
                        .formatted(tls));
        return ws;
    }

    @Test
    void httpsIsServedFromAKeystore() throws Exception {
        Path store = keystore();
        Path ws =
                workspace(
                        "    enabled: true\n    keystore: "
                                + store
                                + "\n    keystore_password: ${file:tls.password}");

        try (ConfigurableApplicationContext ctx =
                KuulServer.start(ws, 0, Map.of("logging.threshold.console", "OFF"))) {
            int port = KuulServer.port(ctx);
            HttpResponse<String> r =
                    client(store)
                            .send(
                                    HttpRequest.newBuilder(
                                                    URI.create(
                                                            "https://localhost:"
                                                                    + port
                                                                    + "/api/v1/health"))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString());
            assertThat(r.body()).contains("\"database\"");

            // the TLS port never serves plain HTTP (an API key sent that way is refused)
            HttpResponse<String> plain =
                    java.net.http.HttpClient.newHttpClient()
                            .send(
                                    HttpRequest.newBuilder(
                                                    URI.create(
                                                            "http://localhost:"
                                                                    + port
                                                                    + "/api/v1/health"))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString());
            assertThat(plain.statusCode()).isEqualTo(400);
            assertThat(plain.body()).doesNotContain("\"database\"");
        }
    }

    @Test
    void missingKeystoreFailsWithFileAndField() {
        KuulConfig.Tls tls = new KuulConfig.Tls(true, null, null, "nope.p12", PASSWORD);

        assertThatThrownBy(() -> TlsConfigurer.properties(tls, tmp))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("kuul.yaml")
                .hasMessageContaining("/server/tls/keystore");
    }

    @Test
    void missingPasswordFailsWithFileAndField() throws Exception {
        Path store = keystore();
        KuulConfig.Tls tls = new KuulConfig.Tls(true, null, null, store.toString(), null);

        assertThatThrownBy(() -> TlsConfigurer.properties(tls, tmp))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/server/tls/keystore_password");
    }

    @Test
    void missingPemCertFailsWithFileAndField() {
        KuulConfig.Tls tls = new KuulConfig.Tls(true, "missing.crt", "missing.key", null, null);

        assertThatThrownBy(() -> TlsConfigurer.properties(tls, tmp))
                .isInstanceOf(ConfigException.class)
                .hasMessageContaining("/server/tls/cert");
    }

    @Test
    void tlsOffMeansNoSslProperties() {
        assertThat(TlsConfigurer.properties(KuulConfig.Tls.disabled(), tmp)).isEmpty();
    }

    private static HttpClient client(Path store) throws Exception {
        KeyStore trust = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            trust.load(in, PASSWORD.toCharArray());
        }
        TrustManagerFactory tmf =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, tmf.getTrustManagers(), null);
        return HttpClient.newBuilder().sslContext(ssl).build();
    }
}
