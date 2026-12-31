package com.erika.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a POJO field to configuration sources.
 * Priority (as in the old Config): system property ({@link #value()} then
 * {@link #aliases()}) &gt; environment variable ({@link #env()} then
 * {@link #envAliases()}) &gt; YAML ({@link #yamlPath()}, relative to the
 * enclosing section, e.g. {@code "browser.url"} inside {@code search})
 * &gt; field default.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface ConfigKey {
    /** Primary system-property name, e.g. {@code "ai.url"}. */
    String value();
    /** Alternative system-property names, tried after {@link #value()}. */
    String[] aliases() default {};
    /** Primary environment-variable name, e.g. {@code "AI_URL"}. */
    String env() default "";
    /** Alternative environment-variable names, tried after {@link #env()}. */
    String[] envAliases() default {};
    /** Dotted YAML path relative to the enclosing section; empty = no YAML source. */
    String yamlPath() default "";
    /** When true, the value is masked as {@code ***} in {@code toString()}. */
    boolean secret() default false;
}
