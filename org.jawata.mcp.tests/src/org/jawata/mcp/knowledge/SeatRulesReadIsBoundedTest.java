package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ExperienceTool;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h z191: the rules read on every tool call waits on the store. A store that stops answering
 * must not hold the call for ever, and must not come back as an empty list that reads as
 * "no rules apply".
 */
class SeatRulesReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";
    private static final String NOT_CONSULTED =
        "The rules that bind compile_workspace were NOT consulted";
    private static final String POSITIVE_LEAD = "Rules that bind compile_workspace:";
    private static final String RULE_SUMMARY =
        "read the error count and say it in the same sentence as the verdict";
    private static final String RULE_TEXT =
        RULE_SUMMARY + " (applies when compile_workspace has just answered)";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private H2ExperienceStore store;

    @BeforeEach
    void setUp() {
        store = H2ExperienceStore.openMemory();
    }

    @AfterEach
    void tearDown() {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: bindingOnTool on a store that does not answer throws after 10 seconds, not an empty list")
    void bindingOnToolOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        ExperienceStore stuck = storeThatDoesNotAnswer(release);
        FutureTask<List<String>> task = new FutureTask<>(() ->
            SeatRules.bindingOnTool(stuck, "compile_workspace"));
        Thread reader = new Thread(task, "seat-rules-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            List<String> answered = task.get(14, TimeUnit.SECONDS);
            fail("the read answered although the store did not: " + answered);
        } catch (ExecutionException e) {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
            assertTrue(e.getCause() instanceof StoreNotAnsweringException,
                "the read throws the store-not-answering error, was " + e.getCause());
            assertEquals(NOT_ANSWERING, e.getCause().getMessage());
            assertTrue(seconds >= 9 && seconds <= 14,
                "after about 10 seconds, was " + seconds + "s");
        } catch (TimeoutException e) {
            fail("the read was still waiting after 14 seconds: nothing bounds it");
        } finally {
            release.countDown();
            reader.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: a tool call whose rules read does not answer finishes and says the rules were not consulted")
    void aStuckStoreDoesNotHoldTheToolCall() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        ExperienceStore stuck = storeThatDoesNotAnswer(release);
        ToolRegistry registry = new ToolRegistry();
        registry.setRuleStore(() -> stuck);
        registry.register(tool("compile_workspace", a -> ToolResponse.success(Map.of("ok", true))));
        FutureTask<ToolResponse> task = new FutureTask<>(() ->
            registry.callTool("compile_workspace", MAPPER.readTree("{}"),
                CallerIdentity.supplied("s1")));
        Thread reader = new Thread(task, "rules-call-reader");
        reader.setDaemon(true);
        reader.start();
        try {
            ToolResponse answer = task.get(14, TimeUnit.SECONDS);
            String steering = steeringOf(answer);
            assertTrue(steering.contains(NOT_CONSULTED), steering);
            assertTrue(steering.contains("this is not an absence"), steering);
            assertTrue(steering.contains(NOT_ANSWERING), steering);
            assertFalse(steering.contains(POSITIVE_LEAD), steering);
        } catch (TimeoutException e) {
            fail("the call was still waiting after 14 seconds: nothing bounds the rules read");
        } finally {
            release.countDown();
            reader.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z191: an accepted rule labelled for the tool is returned unchanged, and rides the answer")
    void anAcceptedRuleIsReturnedUnchanged() throws Exception {
        acceptedRule(RULE_SUMMARY, "tool:compile_workspace");

        List<String> bound = SeatRules.bindingOnTool(store, "compile_workspace");
        assertEquals(List.of(RULE_TEXT), bound, "the rule's own text, unchanged");

        String steering = steeringOf(call(registryWithStore()));
        assertTrue(steering.contains(POSITIVE_LEAD), steering);
        assertTrue(steering.contains(RULE_TEXT), steering);
        assertFalse(steering.contains("NOT consulted"), steering);
    }

    @Test
    @DisplayName("28h z191: a healthy store with no rule for the tool stays silent")
    void aHealthyStoreWithNoRuleStaysSilent() throws Exception {
        assertEquals(List.of(), SeatRules.bindingOnTool(store, "compile_workspace"));

        String steering = steeringOf(call(registryWithStore()));
        assertFalse(steering.contains("Rules that bind"), steering);
        assertFalse(steering.contains("NOT consulted"), steering);
    }

    @Test
    @DisplayName("28h z191: bindingOnTool returns only the rule labelled for that tool, not one for another tool and not an unlabelled one")
    void bindingOnToolReturnsOnlyTheRuleForThatTool() throws Exception {
        acceptedRule("rule for get_diagnostics", "tool:get_diagnostics");
        acceptedRule("rule with no label", "");
        acceptedRule(RULE_SUMMARY, "tool:compile_workspace");

        assertEquals(List.of(RULE_TEXT), SeatRules.bindingOnTool(store, "compile_workspace"),
            "exactly the compile_workspace rule");
    }

    @Test
    @DisplayName("28h z191: bindingOnTool matches the tool label case-insensitively and ignores surrounding blanks")
    void bindingOnToolMatchesTheLabelIgnoringCaseAndBlanks() throws Exception {
        acceptedRule(RULE_SUMMARY, " Tool:Compile_Workspace ");

        assertEquals(List.of(RULE_TEXT), SeatRules.bindingOnTool(store, "compile_workspace"),
            "a rule labelled with odd case and blanks still binds the tool");
    }

    @Test
    @DisplayName("28h z191: a second bindingOnTool read of an unchanged store is served from the cache, not read again")
    void aSecondReadOfAnUnchangedStoreIsServedFromTheCache() throws Exception {
        acceptedRule(RULE_SUMMARY, "tool:compile_workspace");
        AtomicInteger allCalls = new AtomicInteger();
        ExperienceStore counting = countingStore(allCalls, false);

        List<String> first = SeatRules.bindingOnTool(counting, "compile_workspace");
        List<String> second = SeatRules.bindingOnTool(counting, "compile_workspace");

        assertEquals(first, second, "both reads answer the same");
        assertEquals(List.of(RULE_TEXT), second);
        assertEquals(1, allCalls.get(), "the lane is read once for two calls on an unchanged store");
    }

    @Test
    @DisplayName("28h z191: a rule added after a read is seen by the next read, because the store's change stamp moved")
    void aRuleAddedAfterARead_isSeenByTheNextRead() throws Exception {
        acceptedRule(RULE_SUMMARY, "tool:compile_workspace");
        AtomicInteger allCalls = new AtomicInteger();
        ExperienceStore counting = countingStore(allCalls, false);

        assertEquals(List.of(RULE_TEXT), SeatRules.bindingOnTool(counting, "compile_workspace"));
        acceptedRule("a second rule for compile_workspace", "tool:compile_workspace");

        assertEquals(List.of(RULE_TEXT,
                "a second rule for compile_workspace (applies when compile_workspace has just answered)"),
            SeatRules.bindingOnTool(counting, "compile_workspace"),
            "both rules, in the store's order");
        assertEquals(2, allCalls.get(), "the lane was read again after the store changed");
    }

    @Test
    @DisplayName("28h z191: a retired rule is not returned, and a lesson is never returned as a rule text")
    void aRetiredRuleIsNotReturned_andALessonIsNever() throws Exception {
        acceptedRule(RULE_SUMMARY, "tool:compile_workspace");
        assertEquals(List.of(RULE_TEXT), SeatRules.bindingOnTool(store, "compile_workspace"));

        for (StoredEntry e : store.all()) {
            if (KnowledgeLane.RULE_TYPE.equals(e.type())) {
                store.retire(e.id());
            }
        }

        assertEquals(List.of(), SeatRules.bindingOnTool(store, "compile_workspace"),
            "the retired rule is gone, and the source lesson is not a rule text");
    }

    @Test
    @DisplayName("28h z191: a store that cannot say when it changed is read on every call, and the rule is returned each time")
    void aStoreThatCannotSayItsStampIsReadEveryTime() throws Exception {
        acceptedRule(RULE_SUMMARY, "tool:compile_workspace");
        AtomicInteger allCalls = new AtomicInteger();
        ExperienceStore unstamped = countingStore(allCalls, true);

        assertEquals(List.of(RULE_TEXT), SeatRules.bindingOnTool(unstamped, "compile_workspace"));
        assertEquals(List.of(RULE_TEXT), SeatRules.bindingOnTool(unstamped, "compile_workspace"));
        assertEquals(2, allCalls.get(), "with no stamp nothing is cached: two reads, two full reads");
    }

    /** A store that counts its full reads and delegates everything to {@code store}. */
    private ExperienceStore countingStore(AtomicInteger allCalls, boolean nullStamp) {
        return (ExperienceStore) Proxy.newProxyInstance(
            ExperienceStore.class.getClassLoader(),
            new Class<?>[] { ExperienceStore.class },
            (proxy, method, args) -> {
                String name = method.getName();
                if (method.getDeclaringClass() == Object.class) {
                    return switch (name) {
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == (args == null ? null : args[0]);
                        case "toString" -> "counting-store";
                        default -> null;
                    };
                }
                if ("all".equals(name)) {
                    allCalls.incrementAndGet();
                }
                if ("changeStamp".equals(name) && nullStamp) {
                    return null;
                }
                try {
                    return method.invoke(store, args == null ? new Object[0] : args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    /**
     * A store whose change stamp, provenance and full read do not return until {@code release}.
     * Holding an in-memory store's monitor does not stall these reads: {@code withRead} takes
     * that monitor only when a second connection cannot be opened, and {@code provenanceWorkspaceId}
     * is a field.
     */
    private ExperienceStore storeThatDoesNotAnswer(CountDownLatch release) {
        return (ExperienceStore) Proxy.newProxyInstance(
            ExperienceStore.class.getClassLoader(),
            new Class<?>[] { ExperienceStore.class },
            (proxy, method, args) -> {
                String name = method.getName();
                if ("changeStamp".equals(name) || "provenanceWorkspaceId".equals(name)
                        || "all".equals(name)) {
                    release.await(20, TimeUnit.SECONDS);
                }
                if (method.getDeclaringClass() == Object.class) {
                    return switch (name) {
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == (args == null ? null : args[0]);
                        case "toString" -> "store-that-does-not-answer";
                        default -> null;
                    };
                }
                try {
                    return method.invoke(store, args == null ? new Object[0] : args);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException re) {
                        throw re;
                    }
                    if (cause instanceof Error err) {
                        throw err;
                    }
                    throw new IllegalStateException(cause);
                }
            });
    }

    private ToolRegistry registryWithStore() {
        ToolRegistry reg = new ToolRegistry();
        reg.setRuleStore(() -> store);
        reg.register(tool("compile_workspace", a -> ToolResponse.success(Map.of("ok", true))));
        return reg;
    }

    private static Tool tool(String name, Function<JsonNode, ToolResponse> exec) {
        return new Tool() {
            @Override public String getName() {
                return name;
            }
            @Override public String getDescription() {
                return name;
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                return exec.apply(arguments);
            }
        };
    }

    private void acceptedRule(String summary, String label) {
        ExperienceTool experience = new ExperienceTool(() -> null, store);
        String source = idOf(exec(experience, "record", a -> {
            a.put("type", "lesson");
            a.put("summary", "a source lesson for: " + summary);
            a.put("situation", "when a stage is about to be called done");
            a.put("verdict", "failed_avoid");
        }));
        idOf(exec(experience, "promote_rule", a -> {
            a.put("summary", summary);
            a.put("situation", "when compile_workspace has just answered");
            a.put("status", "accepted");
            a.put("operation", label);
            a.putArray("ids").add(source);
        }));
    }

    private ToolResponse exec(ExperienceTool experience, String kind,
            java.util.function.Consumer<ObjectNode> fill) {
        ObjectNode a = MAPPER.createObjectNode();
        a.put("kind", kind);
        fill.accept(a);
        return experience.execute(a);
    }

    @SuppressWarnings("unchecked")
    private String idOf(ToolResponse r) {
        assertTrue(r.isSuccess(), () -> "expected success: " + r.getError());
        return (String) ((Map<String, Object>) r.getData()).get("id");
    }

    private ToolResponse call(ToolRegistry reg) throws Exception {
        return reg.callTool("compile_workspace", MAPPER.readTree("{}"), CallerIdentity.supplied("s1"));
    }

    private static String steeringOf(ToolResponse r) {
        return r.getMeta() == null ? "" : String.valueOf(r.getMeta().getSteering());
    }
}
