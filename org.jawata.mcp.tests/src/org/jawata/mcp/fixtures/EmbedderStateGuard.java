package org.jawata.mcp.fixtures;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.knowledge.EmbeddingServiceTestHooks;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.opentest4j.AssertionFailedError;

/**
 * Fails a test of the {@link EmbedderOff} kind that leaves the embedder switched off. It reads the state before each test
 * and, after the test (passed, failed or thrown), fails it when the property {@code jawata.embed.disabled} reads true
 * though it did not before, or when the shared embedding service stays cached as a disabled one though it was not before:
 * every later test of the JVM that needs the model would see it off. A JVM that was started off is not blamed.
 */
public class EmbedderStateGuard implements BeforeEachCallback, AfterEachCallback {

    private record Before(boolean propertyOff, boolean sharedServiceDisabled) {
    }

    private final Map<String, Before> before = new ConcurrentHashMap<>();

    @Override
    public void beforeEach(ExtensionContext context) {
        before.put(context.getUniqueId(), new Before(SettingKeys.EMBED_DISABLED.flag(),
            EmbeddingServiceTestHooks.sharedServiceIsDisabled()));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        Before was = before.remove(context.getUniqueId());
        if (was == null) {
            return;
        }
        String left = null;
        if (SettingKeys.EMBED_DISABLED.flag() && !was.propertyOff()) {
            left = "the property reads true after the test";
        } else if (EmbeddingServiceTestHooks.sharedServiceIsDisabled() && !was.sharedServiceDisabled()) {
            left = "the shared service was left cached as disabled";
        }
        if (left != null) {
            Class<?> testClass = context.getRequiredTestClass();
            Method testMethod = context.getRequiredTestMethod();
            throw new AssertionFailedError(testClass.getName() + "#" + testMethod.getName()
                + ": the embedder was left switched off (" + left + ")");
        }
    }
}
