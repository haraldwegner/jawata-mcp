package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException;
import org.jawata.mcp.learn.PrecedentRetriever;
import org.jawata.mcp.learn.ToolExperience;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h z191: the meaning-nearest read of the tool-experience lane, made on every tool call, waits
 * on the store. A store that stops answering must throw, not come back as an empty profile or as
 * silence on the tool's answer.
 *
 * <p>The store object's monitor does not hold this read: {@code vectorsOf} calls
 * {@code sharedConnection()}, and that method does not synchronize. What it waits on is the one
 * shared H2 connection, so the stuck case holds that connection from inside a statement.</p>
 */
public class EmbeddingIndexReadIsBoundedTest {

    private static final String NOT_ANSWERING = "the store did not answer within 10 seconds";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Counted down from inside the statement, once the shared connection is busy. */
    private static volatile CountDownLatch connectionHeld;

    /** Released by the test so the statement, and the connection, can finish. */
    private static volatile CountDownLatch connectionRelease;

    @Test
    @DisplayName("28h z191: toolExperienceProfile on a store whose shared connection is held throws after 10 seconds, not an empty map")
    void toolExperienceProfileOnAStuckStoreThrowsAfterTheLimit() throws Exception {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the profile read this test times did NOT run: " + svc.unavailableReason());
        svc.embed("warm the embedder before the timed read");
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            EmbeddingIndex index = new EmbeddingIndex(store, svc);
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = holdTheSharedConnection(store, holding, release);
            try {
                assertTrue(holding.await(5, TimeUnit.SECONDS),
                    "the shared connection is held inside a statement");
                assertStoreDoesNotAnswer(() -> index.toolExperienceProfile("anything"));
            } finally {
                release.countDown();
                holder.join(5_000);
                connectionHeld = null;
                connectionRelease = null;
            }
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: on a healthy store toolExperienceProfile returns the embedded row's id")
    void aHealthyStoreReturnsTheEmbeddedRowsId() throws Exception {
        EmbeddingService svc = EmbeddingService.shared();
        Assumptions.assumeTrue(svc.available(),
            "no embedder — the profile this test reads did NOT run: " + svc.unavailableReason());
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            ToolExperienceStore lane = new ToolExperienceStore(store);
            lane.append(new ToolExperience("s1", "extract com.foo.Bar#baz method",
                "extract", "reverted", "{}"));
            String id = newestId(store);

            Map<String, Double> profile = new EmbeddingIndex(store, svc)
                .toolExperienceProfile("extract com.foo.Bar#baz method");

            assertFalse(profile.isEmpty(), "the profile is the row's scores, not an empty map");
            assertTrue(profile.containsKey(id), "the row's id is a key, profile was " + profile);
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("28h z191: a precedent read that does not answer is said on the tool's own successful answer")
    void aPrecedentReadThatDoesNotAnswerIsSaidOnTheAnswer() throws Exception {
        ToolRegistry registry = registryWith((query, limit) -> {
            throw new StoreNotAnsweringException(NOT_ANSWERING);
        });

        ToolResponse answer = callWithinFiveSeconds(registry);

        assertTrue(answer.isSuccess(), "the tool's own answer stands");
        assertEquals(Boolean.TRUE, ((Map<?, ?>) answer.getData()).get("executed"),
            "the tool's own data is unchanged");
        assertTrue(steeringOf(answer).contains("The store was NOT consulted for precedent on"),
            steeringOf(answer));
    }

    @Test
    @DisplayName("28h z191: a precedent read that answers carries no not-consulted sentence")
    void aPrecedentReadThatAnswersCarriesNoNotConsultedSentence() throws Exception {
        ToolRegistry registry = registryWith((query, limit) -> List.of());

        ToolResponse answer = callWithinFiveSeconds(registry);

        assertTrue(answer.isSuccess());
        assertEquals(Boolean.TRUE, ((Map<?, ?>) answer.getData()).get("executed"));
        assertFalse(steeringOf(answer).contains("The store was NOT consulted for precedent on"),
            steeringOf(answer));
    }

    private static ToolRegistry registryWith(PrecedentRetriever retriever) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "ok_tool";
            }

            @Override
            public String getDescription() {
                return "answers";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of();
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("executed", true));
            }
        });
        registry.setPrecedentRetriever(retriever);
        return registry;
    }

    private static ToolResponse callWithinFiveSeconds(ToolRegistry registry) throws Exception {
        FutureTask<ToolResponse> call = new FutureTask<>(() -> registry.callTool("ok_tool",
            MAPPER.readTree("{\"symbol\":\"com.foo.Bar#baz\"}"), CallerIdentity.supplied("s1")));
        Thread thread = new Thread(call, "precedent-call");
        thread.setDaemon(true);
        thread.start();
        try {
            return call.get(5, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            fail("the call was still waiting after 5 seconds");
            throw e;
        }
    }

    private static String steeringOf(ToolResponse response) {
        return response.getMeta() == null || response.getMeta().getSteering() == null
            ? "" : response.getMeta().getSteering();
    }

    /**
     * H2 runs this while the statement still holds the connection's session, so another thread's
     * statement on that same connection waits.
     */
    public static int holdTheSharedConnection() {
        CountDownLatch held = connectionHeld;
        if (held != null) {
            held.countDown();
        }
        CountDownLatch release = connectionRelease;
        if (release != null) {
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return 0;
    }

    private static Thread holdTheSharedConnection(H2ExperienceStore store, CountDownLatch holding,
            CountDownLatch release) throws Exception {
        connectionHeld = holding;
        connectionRelease = release;
        try (java.sql.Statement s = store.sharedConnection().createStatement()) {
            s.execute("CREATE ALIAS IF NOT EXISTS HOLD_CONNECTION FOR \""
                + EmbeddingIndexReadIsBoundedTest.class.getName() + ".holdTheSharedConnection\"");
        }
        Thread holder = new Thread(() -> {
            try (java.sql.Statement s = store.sharedConnection().createStatement()) {
                s.execute("CALL HOLD_CONNECTION()");
            } catch (Exception e) {
                holding.countDown();
            }
        }, "shared-connection-holder");
        holder.setDaemon(true);
        holder.start();
        return holder;
    }

    private static void assertStoreDoesNotAnswer(Callable<Object> read) throws Exception {
        FutureTask<Object> task = new FutureTask<>(read);
        Thread reader = new Thread(task, "embedding-index-reader");
        reader.setDaemon(true);
        long started = System.nanoTime();
        reader.start();
        try {
            Object answered = task.get(14, TimeUnit.SECONDS);
            fail("the read answered although the shared connection was held: " + answered);
        } catch (ExecutionException e) {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
            assertTrue(e.getCause() instanceof StoreNotAnsweringException,
                "the read throws the store-not-answering error, was " + e.getCause());
            assertEquals(NOT_ANSWERING, e.getCause().getMessage());
            assertTrue(seconds >= 9 && seconds <= 14,
                "after about 10 seconds, was " + seconds + "s");
        } catch (TimeoutException e) {
            fail("the read was still waiting after 14 seconds: nothing bounds it");
        }
    }

    private static String newestId(H2ExperienceStore store) throws Exception {
        try (PreparedStatement ps = store.sharedConnection()
                .prepareStatement("SELECT MAX(id) FROM tool_experience");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next(), "the table answers a maximum id");
            return String.valueOf(rs.getLong(1));
        }
    }
}
