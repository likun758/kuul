package io.kuul.boot;

import io.kuul.governance.config.ConfigException;
import io.kuul.governance.config.KuulConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Maps {@code server.tls} in kuul.yaml to a Spring Boot SSL bundle named {@code kuul} (research
 * R6): PEM {@code cert} + {@code key}, or {@code keystore} + {@code keystore_password} (already
 * resolved from {@code ${ENV}} / {@code ${file:…}}). A missing file or password stops startup with
 * the file and field path. Relative paths resolve against the workspace.
 */
public final class TlsConfigurer {

    static final String BUNDLE = "kuul";
    private static final String FILE = "kuul.yaml";

    private TlsConfigurer() {}

    /** Spring properties for the HTTPS listener; empty when TLS is off. */
    public static Map<String, String> properties(KuulConfig.Tls tls, Path workspace) {
        Map<String, String> out = new LinkedHashMap<>();
        if (tls == null || !tls.enabled()) {
            return out;
        }
        if (tls.keystore() != null) {
            Path store = existing(workspace, tls.keystore(), "/server/tls/keystore");
            if (tls.keystorePassword() == null || tls.keystorePassword().isEmpty()) {
                throw new ConfigException(
                        FILE,
                        "/server/tls/keystore_password",
                        "a keystore needs keystore_password, e.g. ${KUUL_TLS_KEYSTORE_PASSWORD}");
            }
            String name = String.valueOf(store.getFileName()).toLowerCase(Locale.ROOT);
            String prefix = "spring.ssl.bundle.jks." + BUNDLE + ".keystore.";
            out.put(prefix + "location", "file:" + store);
            out.put(prefix + "password", tls.keystorePassword());
            out.put(
                    prefix + "type",
                    name.endsWith(".p12") || name.endsWith(".pfx") ? "PKCS12" : "JKS");
        } else {
            if (tls.cert() == null) {
                throw new ConfigException(
                        FILE, "/server/tls/cert", "TLS needs cert + key (PEM) or a keystore");
            }
            if (tls.key() == null) {
                throw new ConfigException(FILE, "/server/tls/key", "TLS needs the PEM key");
            }
            Path cert = existing(workspace, tls.cert(), "/server/tls/cert");
            Path key = existing(workspace, tls.key(), "/server/tls/key");
            String prefix = "spring.ssl.bundle.pem." + BUNDLE + ".keystore.";
            out.put(prefix + "certificate", "file:" + cert);
            out.put(prefix + "private-key", "file:" + key);
        }
        out.put("server.ssl.bundle", BUNDLE);
        return out;
    }

    private static Path existing(Path workspace, String path, String pointer) {
        Path p = workspace.resolve(path).toAbsolutePath().normalize();
        if (!Files.isRegularFile(p)) {
            throw new ConfigException(FILE, pointer, "file not found: " + p);
        }
        return p;
    }
}
