package org.jawata.mcp.knowledge;

/**
 * Drops the process-wide {@link EmbeddingService} so the next test that asks for it decides again (Sprint 28k, Stage 9). An engine
 * test that boots the engine with embedding switched off leaves the cached service switched off for the rest of the JVM, and every
 * later test that needs the real model then finds none and aborts. The reset itself is package-private in the host bundle; this
 * lives in its package, as the test fragment can, so a test in another package can call it.
 */
public final class EmbeddingServiceTestHooks {

    private EmbeddingServiceTestHooks() {
    }

    /** Forget the cached service, so the next ask re-reads the settings and loads the model if it is switched on. */
    public static void forgetTheSharedService() {
        EmbeddingService.resetForTests();
    }

    /**
     * Whether the cached shared service is a disabled one, read without creating a service (no model load): true only when a
     * service is cached and its reason for being unavailable starts with {@code disabled via}.
     */
    public static boolean sharedServiceIsDisabled() {
        try {
            java.lang.reflect.Field field = EmbeddingService.class.getDeclaredField("instance");
            field.setAccessible(true);
            EmbeddingService cached = (EmbeddingService) field.get(null);
            if (cached == null) {
                return false;
            }
            String reason = cached.unavailableReason();
            return reason != null && reason.startsWith("disabled via");
        } catch (ReflectiveOperationException | RuntimeException refused) {
            throw new IllegalStateException("the cached embedding service cannot be read: " + refused, refused);
        }
    }
}
