package org.jawata.mcp.fixtures;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.knowledge.EmbeddingService;
import org.jawata.mcp.knowledge.EmbeddingServiceTestHooks;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.opentest4j.AssertionFailedError;

/**
 * The guard of the {@link EmbedderOff} tests fails a test that leaves the embedder switched off, by the property or by a shared
 * service that stays cached as a disabled one. The stand-ins below carry no test annotation and are never discovered by the
 * suite: this class calls the guard's callbacks itself, around a stand-in's method, with a minimal stand-in context.
 */
class EmbedderStateGuardTest {

    private static final String PROPERTY = EmbeddingService.DISABLE_PROPERTY;
    private static final AtomicInteger IDS = new AtomicInteger();

    /** Stand-ins; their methods are plain methods, not tests. */
    public static class StandIns {
        public void leavesTheEmbedderOff() {
            System.setProperty(PROPERTY, "true");
        }

        public void switchesItOffAndBack() {
            System.setProperty(PROPERTY, "true");
            System.clearProperty(PROPERTY);
        }

        public void cachesADisabledServiceAndPutsThePropertyBack() {
            System.setProperty(PROPERTY, "true");
            EmbeddingService.shared();
            System.clearProperty(PROPERTY);
        }

        public void throwsItsOwnExceptionAndLeavesTheEmbedderOff() {
            System.setProperty(PROPERTY, "true");
            throw new IllegalStateException("the stand-in's own failure");
        }

        public void switchesItOffAndBackAndForgetsTheService() {
            System.setProperty(PROPERTY, "true");
            EmbeddingService.shared();
            System.clearProperty(PROPERTY);
            EmbeddingServiceTestHooks.forgetTheSharedService();
        }

        public void changesNothing() {
        }
    }

    /** What the guard answered after the stand-in's method: null when it let the test pass. */
    private static AssertionFailedError guardAnswer(String standInMethod, String propertyBefore) throws Exception {
        String previous = System.getProperty(PROPERTY);
        try {
            EmbeddingServiceTestHooks.forgetTheSharedService();
            if (propertyBefore == null) {
                System.clearProperty(PROPERTY);
            } else {
                System.setProperty(PROPERTY, propertyBefore);
            }
            Method method = StandIns.class.getMethod(standInMethod);
            ExtensionContext context = contextOf(method);
            EmbedderStateGuard guard = new EmbedderStateGuard();
            guard.beforeEach(context);
            try {
                method.invoke(new StandIns());
            } catch (InvocationTargetException ownFailure) {
                // the stand-in's own exception: the guard still runs after it, as JUnit runs afterEach after a failed test
            }
            try {
                guard.afterEach(context);
                return null;
            } catch (AssertionFailedError failed) {
                return failed;
            }
        } finally {
            if (previous == null) {
                System.clearProperty(PROPERTY);
            } else {
                System.setProperty(PROPERTY, previous);
            }
            EmbeddingServiceTestHooks.forgetTheSharedService();
        }
    }

    private static ExtensionContext contextOf(Method method) {
        String id = "[stand-in:" + IDS.incrementAndGet() + "]";
        return (ExtensionContext) Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),
            new Class<?>[] {ExtensionContext.class}, (proxy, called, args) -> switch (called.getName()) {
                case "getRequiredTestClass" -> StandIns.class;
                case "getRequiredTestMethod" -> method;
                case "getDisplayName" -> method.getName();
                case "getUniqueId" -> id;
                case "toString" -> id;
                case "hashCode" -> id.hashCode();
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(called.getName());
            });
    }

    private static void assertFailedWith(AssertionFailedError failed, String method, String reason) {
        assertNotNull(failed, "the guard must fail the stand-in " + method);
        String message = failed.getMessage();
        assertTrue(message.contains(StandIns.class.getName() + "#" + method), message);
        assertTrue(message.contains("the embedder was left switched off"), message);
        assertTrue(message.contains(reason), message);
    }

    @Test
    @DisplayName("a test that switches the embedder off and does not switch it back is failed, naming the class and the method")
    void aTestThatLeavesThePropertyOnIsFailed() throws Exception {
        assertFailedWith(guardAnswer("leavesTheEmbedderOff", null), "leavesTheEmbedderOff",
            "the property reads true after the test");
    }

    @Test
    @DisplayName("a test that switches the embedder off and back is not failed")
    void aTestThatSwitchesItBackIsNotFailed() throws Exception {
        assertNull(guardAnswer("switchesItOffAndBack", null));
    }

    @Test
    @DisplayName("a test that leaves a disabled shared service cached is failed, though it put the property back")
    void aTestThatLeavesADisabledServiceCachedIsFailed() throws Exception {
        assertFailedWith(guardAnswer("cachesADisabledServiceAndPutsThePropertyBack", null),
            "cachesADisabledServiceAndPutsThePropertyBack", "the shared service was left cached as disabled");
    }

    @Test
    @DisplayName("a test that threw its own exception and left the embedder off is still failed by the guard")
    void aTestThatThrewAndLeftTheEmbedderOffIsStillFailed() throws Exception {
        assertFailedWith(guardAnswer("throwsItsOwnExceptionAndLeavesTheEmbedderOff", null),
            "throwsItsOwnExceptionAndLeavesTheEmbedderOff", "the property reads true after the test");
    }

    @Test
    @DisplayName("a test that switches the embedder off and back and forgets the service is not failed")
    void aTestThatSwitchesItBackAndForgetsTheServiceIsNotFailed() throws Exception {
        assertNull(guardAnswer("switchesItOffAndBackAndForgetsTheService", null));
    }

    @Test
    @DisplayName("a JVM that already had the embedder off is not blamed for a test that changes nothing")
    void aTestThatChangesNothingInAnOffJvmIsNotFailed() throws Exception {
        assertNull(guardAnswer("changesNothing", "true"));
    }
}
