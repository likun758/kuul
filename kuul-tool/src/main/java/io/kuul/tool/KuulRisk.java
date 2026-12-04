package io.kuul.tool;

import io.kuul.core.model.ToolSpec;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Risk level of a {@code @Tool} method. HIGH tools ({@code shell}, {@code write_file}, {@code
 * http_post}, ...) can only be granted by name, never through a wildcard. Defaults to LOW.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface KuulRisk {
    ToolSpec.Risk value();
}
