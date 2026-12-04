package io.kuul.tool.plugin;

import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.tool.BuiltinToolAdapter;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;

/**
 * Finds Java tools in {@code .kuul/plugins/*.jar}: every public, concrete class with a public
 * no-argument constructor and at least one {@code @Tool} method becomes {@code PLUGIN} tools
 * through {@link BuiltinToolAdapter}. Each JAR gets its own class loader, kept open while kuul
 * runs. Plugins are trusted code installed by the operator; their calls still go through the tool
 * pipeline (policy, schema, audit).
 */
public final class PluginToolScanner implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(PluginToolScanner.class);

    private final Path dir;
    private final List<URLClassLoader> loaders = new ArrayList<>();

    public PluginToolScanner(Path dir) {
        this.dir = dir;
    }

    /** All plugin tools; a class or JAR that fails is logged and skipped. */
    public List<KuulTool> scan() {
        List<KuulTool> tools = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return tools;
        }
        List<Path> jars;
        try (Stream<Path> s = Files.list(dir)) {
            jars =
                    s.filter(p -> String.valueOf(p.getFileName()).endsWith(".jar"))
                            .sorted()
                            .toList();
        } catch (IOException e) {
            LOG.warn("plugin directory {} cannot be listed: {}", dir, e.getMessage());
            return tools;
        }
        for (Path jar : jars) {
            tools.addAll(scanJar(jar));
        }
        return tools;
    }

    private List<KuulTool> scanJar(Path jar) {
        List<KuulTool> tools = new ArrayList<>();
        URLClassLoader loader;
        try {
            loader =
                    new URLClassLoader(
                            new URL[] {jar.toUri().toURL()},
                            PluginToolScanner.class.getClassLoader());
        } catch (MalformedURLException e) {
            LOG.warn("plugin {} skipped: {}", jar, e.getMessage());
            return tools;
        }
        loaders.add(loader);
        try (JarFile file = new JarFile(jar.toFile())) {
            Enumeration<JarEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.endsWith(".class")
                        || name.contains("$")
                        || name.endsWith("-info.class")) {
                    continue;
                }
                String className =
                        name.substring(0, name.length() - ".class".length()).replace('/', '.');
                try {
                    Class<?> type = Class.forName(className, false, loader);
                    if (isToolClass(type)) {
                        Object bean = type.getConstructor().newInstance();
                        tools.addAll(BuiltinToolAdapter.from(bean, ToolSpec.Source.PLUGIN));
                        LOG.info("plugin tools loaded from {} ({})", className, jar.getFileName());
                    }
                } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
                    LOG.warn(
                            "plugin class {} in {} skipped: {}",
                            className,
                            jar.getFileName(),
                            e.getClass().getSimpleName());
                }
            }
        } catch (IOException e) {
            LOG.warn("plugin {} cannot be read: {}", jar, e.getMessage());
        }
        return tools;
    }

    private static boolean isToolClass(Class<?> type) {
        int m = type.getModifiers();
        if (!Modifier.isPublic(m) || Modifier.isAbstract(m) || type.isInterface()) {
            return false;
        }
        for (Method method : type.getMethods()) {
            if (method.isAnnotationPresent(Tool.class)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void close() {
        for (URLClassLoader loader : loaders) {
            try {
                loader.close();
            } catch (IOException e) {
                LOG.debug("closing a plugin class loader failed", e);
            }
        }
        loaders.clear();
    }
}
