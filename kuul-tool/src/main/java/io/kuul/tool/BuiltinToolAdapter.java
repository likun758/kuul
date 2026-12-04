package io.kuul.tool;

import io.kuul.core.model.ToolResult;
import io.kuul.core.model.ToolSpec;
import io.kuul.core.tool.KuulTool;
import io.kuul.core.tool.ToolContext;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.util.json.schema.JsonSchemaGenerator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Turns the {@code @Tool} methods of a bean into {@link KuulTool}s. Spring AI is used only to
 * generate the input schema; execution stays with {@code ToolExecutor}, which is the only caller of
 * {@link KuulTool#execute} (constitution IV, V). A parameter of type {@link ToolContext} is filled
 * by kuul and hidden from the schema.
 */
public final class BuiltinToolAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private BuiltinToolAdapter() {}

    /** One built-in tool per public {@code @Tool} method of {@code bean}, sorted by name. */
    public static List<KuulTool> from(Object bean) {
        return from(bean, ToolSpec.Source.BUILTIN);
    }

    /** One tool per public {@code @Tool} method of {@code bean}, with the given source. */
    public static List<KuulTool> from(Object bean, ToolSpec.Source source) {
        List<KuulTool> tools = new ArrayList<>();
        for (Method m : bean.getClass().getMethods()) {
            Tool annotation = m.getAnnotation(Tool.class);
            if (annotation == null || Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            tools.add(new MethodTool(bean, m, spec(m, annotation, source)));
        }
        tools.sort(Comparator.comparing(t -> t.spec().name()));
        return tools;
    }

    private static ToolSpec spec(Method m, Tool annotation, ToolSpec.Source source) {
        String name = annotation.name().isBlank() ? m.getName() : annotation.name();
        String description =
                annotation.description().isBlank() ? m.getName() : annotation.description();
        KuulRisk risk = m.getAnnotation(KuulRisk.class);
        return new ToolSpec(
                name,
                description,
                schema(m),
                risk == null ? ToolSpec.Risk.LOW : risk.value(),
                source);
    }

    /** Spring AI's generated schema, without the {@link ToolContext} parameters. */
    private static JsonNode schema(Method m) {
        ObjectNode schema =
                (ObjectNode) JSON.readTree(JsonSchemaGenerator.generateForMethodInput(m));
        for (Parameter p : m.getParameters()) {
            if (!ToolContext.class.isAssignableFrom(p.getType())) {
                continue;
            }
            if (schema.get("properties") instanceof ObjectNode props) {
                props.remove(p.getName());
            }
            if (schema.get("required") instanceof ArrayNode required) {
                ArrayNode kept = JsonNodeFactory.instance.arrayNode();
                required.values()
                        .forEach(v -> {
                            if (!p.getName().equals(v.asString())) {
                                kept.add(v);
                            }
                        });
                schema.set("required", kept);
            }
        }
        return schema;
    }

    /** A {@code @Tool} method as a {@link KuulTool}. */
    private record MethodTool(Object bean, Method method, ToolSpec spec) implements KuulTool {

        @Override
        public ToolResult execute(JsonNode input, ToolContext ctx) {
            Parameter[] params = method.getParameters();
            Object[] args = new Object[params.length];
            for (int i = 0; i < params.length; i++) {
                Parameter p = params[i];
                if (ToolContext.class.isAssignableFrom(p.getType())) {
                    args[i] = ctx;
                    continue;
                }
                JsonNode value = input == null ? null : input.get(p.getName());
                args[i] =
                        value == null || value.isNull()
                                ? null
                                : JSON.treeToValue(
                                        value, JSON.constructType(p.getParameterizedType()));
            }
            Object out;
            try {
                out = method.invoke(bean, args);
            } catch (InvocationTargetException e) {
                // the tool's own exception reaches ToolExecutor unwrapped, so its type and
                // message end up in the ToolResult
                if (e.getCause() instanceof RuntimeException) {
                    throw (RuntimeException) e.getCause();
                }
                throw new IllegalStateException(
                        e.getCause() == null ? "tool failed" : e.getCause().getMessage(), e);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("tool method is not accessible: " + method, e);
            }
            if (out instanceof ToolResult r) {
                return r;
            }
            if (out == null) {
                return ToolResult.ok("");
            }
            return ToolResult.ok(out instanceof String s ? s : JSON.writeValueAsString(out));
        }
    }
}
