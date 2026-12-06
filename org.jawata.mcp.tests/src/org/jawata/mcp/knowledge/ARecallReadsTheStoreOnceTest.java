package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The macOS CI runs of 4.6.27 to 4.6.29: KnowledgeUnavailableTest's second recall, over a store whose every read stalls 800 ms, went past the
 * 10 s default budget, because one recall took a whole-store snapshot once per lane, and a store with no change stamp is read whole on each.
 */
class ARecallReadsTheStoreOnceTest {

    @Test
    @DisplayName("macOS CI 4.6.29: one recall over every lane reads a store without a change stamp whole once, not once per lane")
    void oneRecallReadsTheWholeStoreOnce() {
        ExperienceStore target = new UnreadableStore(0, true);
        AtomicInteger wholeReads = new AtomicInteger();
        ExperienceStore counted = (ExperienceStore) Proxy.newProxyInstance(ExperienceStore.class.getClassLoader(),
            new Class<?>[] {ExperienceStore.class}, (proxy, method, args) -> {
                if ("all".equals(method.getName()) && method.getParameterCount() == 0) {
                    wholeReads.incrementAndGet();
                }
                try {
                    return method.invoke(target, args);
                } catch (InvocationTargetException thrown) {
                    throw thrown.getCause();
                }
            });
        ExperienceRetrieval retrieval = ExperienceRetrieval.keywordOnly(counted, () -> null);

        Map<String, Object> answer = retrieval.recall(new RecallQuery("com.example.Anything", null, null, null, null, LaneScope.everyLane()),
            QualityLedger.SURFACE_QUESTION_HOOK);

        assertEquals(ExperienceRetrieval.RESULT_ABSENCE, answer.get("result"), "CONTROL: the recall did not answer: " + answer);
        assertTrue(wholeReads.get() <= 1, "THE CLAIM: one recall read the whole store " + wholeReads.get() + " times");
    }
}
