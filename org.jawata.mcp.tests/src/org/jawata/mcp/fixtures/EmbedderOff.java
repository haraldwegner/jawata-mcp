package org.jawata.mcp.fixtures;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Marks a test that switches the embedder off by itself. It carries the tag {@code embedder-off} and the
 * {@link EmbedderStateGuard}, which fails the test when it leaves the embedder switched off afterwards.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
@Tag("embedder-off")
@ExtendWith(EmbedderStateGuard.class)
public @interface EmbedderOff {
}
