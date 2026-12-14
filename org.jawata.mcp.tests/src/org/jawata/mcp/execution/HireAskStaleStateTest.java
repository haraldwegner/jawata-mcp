package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes row 28hb-153 (Q6): hire(action=ask) answers each hire from the engine's state at the moment of the ask and says which part of the
 * answer is stale. A hire that works inside a turn is reached never and a lead when its turn ends, so what is read from the answer later can be
 * out of date: a hire shown working after it had ended. Every row has {@code state} and {@code askedAtMillis}; a row has {@code stale} (the part
 * names facts, says, saidEarlier) and {@code staleBecause} (one sentence per part) only when something is stale, and {@code endedSinceAsk} only
 * when the hire ended after the ask.
 */
class HireAskStaleStateTest {

    private final Map<String, CountDownLatch> ends = new HashMap<>();
    private final Map<String, Thread> threads = new HashMap<>();
    private final List<HireRegistry.Inbox> inboxes = new java.util.ArrayList<>();
    /** What a hire thread is told to do while it is held, by plan id (28hb-155): its own calls, such as nowWaiting, run on its own thread. */
    private final Map<String, java.util.concurrent.BlockingQueue<Runnable>> commands = new HashMap<>();
    /** The background hires of a test, as seat and plan id: once ended they stay among the running until their report is kept, which teardown does. */
    private final List<String[]> endedInTheBackground = new java.util.ArrayList<>();
    /** Whether the next {@link #heldHire} is a background hire. */
    private boolean nextHireIsBackground;

    @AfterEach
    void endTheHires() throws InterruptedException {
        for (HireRegistry.Inbox inbox : inboxes) {
            inbox.close();
        }
        ends.values().forEach(CountDownLatch::countDown);
        for (Thread thread : threads.values()) {
            thread.join(5_000);
        }
        for (String[] background : endedInTheBackground) {
            HireRegistry.shared().record(background[0], "q6 " + background[1],
                new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("plan", background[1]).put("name", "q7"));
        }
    }

    /** Runs this on the thread of the hire of this plan and returns when it has run. */
    private void onHire(String planId, Runnable command) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        commands.get(planId).add(() -> {
            command.run();
            done.countDown();
        });
        assertTrue(done.await(5, TimeUnit.SECONDS), "the hire of " + planId + " did not run the command");
    }

    /**
     * Asks the team of this key while the lead of this plan, whose inbox is pausing, is asked for its own words: when the ask waits for that answer, every
     * row has been read once, so {@code duringTheAsk} changes the team after the snapshot and before the answer is built. Then the lead answers.
     */
    private Map<String, Object> askWhileTheLeadAnswers(String key, String leadPlan, String leadSays, Change duringTheAsk) throws Exception {
        HireRegistry.Inbox inbox = inboxOf(leadPlan);
        inbox.pausing(true);
        AtomicReference<Map<String, Object>> answer = new AtomicReference<>();
        Thread asking = new Thread(() -> answer.set(HireRegistry.shared().askTeam(key, "main", "what are you doing?", 10_000)));
        asking.setDaemon(true);
        asking.start();
        for (int i = 0; i < 250 && !(inbox.hasQuestion() && asking.getState() == Thread.State.TIMED_WAITING); i++) {
            Thread.sleep(20);
        }
        assertTrue(inbox.hasQuestion() && asking.getState() == Thread.State.TIMED_WAITING,
            "CONTROL: the ask is not waiting for the lead's answer, so nothing changes in the middle of it");
        duringTheAsk.make();
        HireRegistry.shared().answered(inbox.takeQuestion().orElseThrow(), leadSays);
        asking.join(5_000);
        assertNotNull(answer.get(), "the ask did not answer");
        return answer.get();
    }

    /** A change of the team made in the middle of an ask. */
    private interface Change {
        void make() throws Exception;
    }

    /** Every row of the answer's tree, the nested {@code team} rows included. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> allRows(Object team) {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (Object row : (List<Object>) team) {
            Map<String, Object> asRow = (Map<String, Object>) row;
            rows.add(asRow);
            if (asRow.containsKey("team")) {
                rows.addAll(allRows(asRow.get("team")));
            }
        }
        return rows;
    }

    /** The invariant of 28hb-155: each count of the answer is the number of rows of its tree that say the same. */
    @SuppressWarnings("unchecked")
    private static void assertCountsAreTheRows(Map<String, Object> answer) {
        List<Map<String, Object>> rows = allRows(answer.get("team"));
        Map<String, Object> counts = (Map<String, Object>) answer.get("counts");
        String seen = "counts " + counts + " against rows " + rows.stream().map(row -> row.get("planId") + "=" + row.get("state")).toList();
        assertAll(
            () -> assertEquals(rows.size(), ((Number) counts.get("hires")).intValue(), "hires: " + seen),
            () -> assertEquals(rows.stream().filter(row -> "working".equals(row.get("state"))).count(), ((Number) counts.get("working")).longValue(), "working: " + seen),
            () -> assertEquals(rows.stream().filter(row -> "waiting".equals(row.get("state"))).count(), ((Number) counts.get("waiting")).longValue(), "waiting: " + seen),
            () -> assertEquals(rows.stream().filter(row -> "ended".equals(row.get("state"))).count(), ((Number) counts.get("ended")).longValue(), "ended: " + seen),
            () -> assertEquals(rows.stream().filter(row -> row.containsKey("says")).count(), ((Number) counts.get("ownWords")).longValue(), "ownWords: " + seen),
            () -> assertEquals(rows.stream().filter(row -> row.containsKey("answeredBy")).count(), ((Number) counts.get("fromFacts")).longValue(), "fromFacts: " + seen),
            () -> assertEquals(rows.stream().filter(row -> row.get("claim") instanceof String claim && claim.startsWith(HireRegistry.NOT_BACKED)).count(),
                ((Number) counts.get("claimsNotBacked")).longValue(), "claimsNotBacked: " + seen));
    }

    /** Starts a hire of this plan on its own thread, held until {@link #endHire}; {@code atStart} runs on that thread once its plan is open. */
    private void heldHire(String seat, String planId, String leadId, Runnable atStart) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch end = new CountDownLatch(1);
        java.util.concurrent.BlockingQueue<Runnable> todo = new java.util.concurrent.LinkedBlockingQueue<>();
        commands.put(planId, todo);
        boolean background = nextHireIsBackground;
        nextHireIsBackground = false;
        Thread thread = new Thread(() -> {
            if (background) {
                HireRegistry.shared().nextHireIsBackground();
            }
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "q6 " + planId, "", leadId, Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                atStart.run();
                registered.countDown();
                while (!end.await(10, TimeUnit.MILLISECONDS)) {
                    for (Runnable command = todo.poll(); command != null; command = todo.poll()) {
                        command.run();
                    }
                }
            } catch (InterruptedException stopped) {
                // stopped
            }
        });
        thread.setDaemon(true);
        ends.put(planId, end);
        threads.put(planId, thread);
        if (background) {
            endedInTheBackground.add(new String[] {seat, planId});
        }
        thread.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the " + seat + " hire did not register");
    }

    private void endHire(String planId) throws InterruptedException {
        ends.get(planId).countDown();
        threads.get(planId).join(5_000);
    }

    private HireRegistry.Inbox inboxOf(String planId) {
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(planId);
        inboxes.add(inbox);
        return inbox;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> rowOf(Map<String, Object> answer, String planId) {
        for (Object row : (List<Object>) answer.get("team")) {
            Map<String, Object> asRow = (Map<String, Object>) row;
            if (planId.equals(asRow.get("planId"))) {
                return asRow;
            }
        }
        throw new AssertionError("no row for " + planId + " in " + answer);
    }

    @Test
    @DisplayName("2e W19: Ask the team says for each hire what it read so far, by kind and by arrival, and names the items more than one of the hires read with who read them")
    @SuppressWarnings("unchecked")
    void askTheTeamSaysWhatEachHireReadAndWhatMoreThanOneRead() throws Exception {
        heldHire("developer", "plan-w19-one", "w19-key-1", () -> { });
        heldHire("developer", "plan-w19-two", "w19-key-1", () -> { });
        ReadRecord.shared().record("plan-w19-one", new ReadRecord.Read(ReadRecord.Kind.DOCUMENT_WHOLE, "/repo/the-plan.md", 4_000));
        ReadRecord.shared().record("plan-w19-one", new ReadRecord.Read(ReadRecord.Kind.COMPILER_ANSWER, "inspect {}", 300));
        ReadRecord.shared().record("plan-w19-two", new ReadRecord.Read(ReadRecord.Kind.DOCUMENT_SECTION, "/repo/the-plan.md", 500));

        Map<String, Object> answer = HireRegistry.shared().askTeam("w19-key-1", "main", "what are you doing?", 100);
        Map<String, Object> read = (Map<String, Object>) rowOf(answer, "plan-w19-one").get("read");
        List<Map<String, Object>> shared = (List<Map<String, Object>>) answer.getOrDefault("readByMoreThanOne", List.of());

        assertAll(
            () -> assertEquals(2, read == null ? -1 : read.get("reads"), "THE CLAIM: the row of a hire does not say what it read: " + rowOf(answer, "plan-w19-one")),
            () -> assertEquals("{compilerAnswer={reads=1, chars=300}, documentWhole={reads=1, chars=4000}}", String.valueOf(read == null ? null : read.get("byKind"))),
            () -> assertEquals("[{kind=first, reads=2, chars=4300}]", String.valueOf(read == null ? null : read.get("arrivals"))),
            () -> assertEquals(1, shared.size(), "THE CLAIM: the answer does not name the one item both hires read: " + answer.get("readByMoreThanOne")),
            () -> assertEquals("/repo/the-plan.md", shared.isEmpty() ? "" : shared.get(0).get("item")),
            () -> assertEquals(2, shared.isEmpty() ? 0 : ((List<?>) shared.get(0).get("readBy")).size(), "who read it: " + shared),
            () -> assertEquals(4_500L, shared.isEmpty() ? 0L : shared.get(0).get("chars"), "how much in all: " + shared));
    }

    @Test
    @DisplayName("28hb-153 (1): a hire that works and is asked has the state working, read at the ask, and nothing stale")
    void aWorkingHireIsWorkingAndNothingIsStale() throws Exception {
        heldHire("developer", "plan-q6-work", "q6-key-1", () -> { });

        Map<String, Object> row = rowOf(HireRegistry.shared().askTeam("q6-key-1", "main", "what are you doing?", 100), "plan-q6-work");

        assertAll(
            () -> assertEquals("working", row.get("state"), String.valueOf(row)),
            () -> assertTrue(row.get("askedAtMillis") instanceof Number, "the row carries the time of the ask: " + row),
            () -> assertFalse(row.containsKey("stale"), "nothing of a working hire is stale: " + row),
            () -> assertFalse(row.containsKey("staleBecause"), String.valueOf(row)),
            () -> assertFalse(row.containsKey("endedSinceAsk"), String.valueOf(row)));
    }

    @Test
    @DisplayName("28hb-153 (2), K5: a hire that ends after the ask is shown working as of the ask, with endedSinceAsk; its facts are as of the ask too, so none is named stale")
    void aHireThatEndedSinceTheAskSaysSoAndNamesNothingStale() throws Exception {
        heldHire("pm", "plan-q6-lead2", "q6-key-2", () -> { });
        HireRegistry.Inbox inbox = inboxOf("plan-q6-lead2");
        inbox.pausing(true);
        AtomicReference<Map<String, Object>> answer = new AtomicReference<>();
        Thread asking = new Thread(() -> answer.set(HireRegistry.shared().askTeam("q6-key-2", "main", "what are you doing?", 10_000)));
        asking.setDaemon(true);
        asking.start();
        for (int i = 0; i < 250 && !inbox.hasQuestion(); i++) {
            Thread.sleep(20);
        }
        assertTrue(inbox.hasQuestion(), "CONTROL: the question did not reach the lead's inbox, so the ask is not waiting for it");

        endHire("plan-q6-lead2");
        inbox.close();
        asking.join(5_000);

        assertNotNull(answer.get(), "the ask did not answer");
        Map<String, Object> row = rowOf(answer.get(), "plan-q6-lead2");
        assertAll(
            () -> assertEquals("working", row.get("state"), "the state as of the ask: " + row),
            () -> assertEquals(Boolean.TRUE, row.get("endedSinceAsk"), String.valueOf(row)),
            () -> assertTrue(String.valueOf(((Map<?, ?>) row.get("facts")).get("state")).startsWith("working"), "its facts are as of the ask: " + row),
            () -> assertFalse(row.containsKey("stale"), "its facts were read at the ask, so nothing of it is stale: " + row),
            () -> assertFalse(row.containsKey("staleBecause"), String.valueOf(row)));
    }

    @Test
    @DisplayName("28hb-153 (3): a lead asked inside its turn is answered when its turn ends, and the row says its words are stale")
    void aLeadInsideItsTurnNamesItsWordsStale() throws Exception {
        heldHire("pm", "plan-q6-lead3", "q6-key-3", () -> { });
        inboxOf("plan-q6-lead3");

        Map<String, Object> row = rowOf(HireRegistry.shared().askTeam("q6-key-3", "main", "what are you doing?", 100), "plan-q6-lead3");

        assertAll(
            () -> assertEquals(List.of("says"), row.get("stale"), String.valueOf(row)),
            () -> assertTrue(row.get("staleBecause") instanceof List<?> why && why.size() == 1
                && String.valueOf(why.get(0)).contains("answered when its turn ends"), String.valueOf(row)),
            () -> assertFalse(row.containsKey("endedSinceAsk"), String.valueOf(row)));
    }

    @Test
    @DisplayName("28hb-153 (4): an answer from an earlier question is named stale")
    void anEarlierAnswerIsNamedStale() throws Exception {
        heldHire("developer", "plan-q6-earlier", "q6-key-4",
            () -> HireRegistry.shared().answered(new HireRegistry.Question("main", "and before?"), "I was compiling"));

        Map<String, Object> row = rowOf(HireRegistry.shared().askTeam("q6-key-4", "main", "what are you doing?", 100), "plan-q6-earlier");

        assertAll(
            () -> assertEquals("I was compiling", row.get("saidEarlier"), String.valueOf(row)),
            () -> assertEquals(List.of("saidEarlier"), row.get("stale"), String.valueOf(row)),
            () -> assertTrue(row.get("staleBecause") instanceof List<?> why && why.size() == 1, String.valueOf(row)));
    }

    @Test
    @DisplayName("28hb-168 (a), K5: a hire that starts waiting after the ask keeps state and facts as of the ask, working, and names nothing stale")
    void aHireThatStartedWaitingSinceTheAskIsAsReadAtTheAsk() throws Exception {
        heldHire("pm", "plan-q7-a-lead", "q7-key-a", () -> { });

        Map<String, Object> answer = askWhileTheLeadAnswers("q7-key-a", "plan-q7-a-lead", "I am working",
            () -> onHire("plan-q7-a-lead", () -> HireRegistry.shared().nowWaiting()));

        Map<String, Object> row = rowOf(answer, "plan-q7-a-lead");
        assertAll(
            () -> assertEquals("working", row.get("state"), "the state as of the ask: " + row),
            () -> assertTrue(String.valueOf(((Map<?, ?>) row.get("facts")).get("state")).startsWith("working"), "its facts are as of the ask: " + row),
            () -> assertFalse(row.containsKey("stale"), "its facts were read at the ask, so nothing of it is stale: " + row),
            () -> assertFalse(row.containsKey("endedSinceAsk"), "it did not end: " + row));
    }

    @Test
    @DisplayName("28hb-155 (b): the counts of the answer are the rows of its tree, for a team that works, waits, has ended and has a lead asked at its next pause")
    void theCountsAreTheRowsOfAMixedTeam() throws Exception {
        String key = "q7-key-b";
        heldHire("developer", "plan-q7-b-work", key, () -> { });
        heldHire("developer", "plan-q7-b-wait", key, () -> { });
        HireRegistry.shared().waitingOn("plan-q7-b-wait", "its hire");
        nextHireIsBackground = true;
        heldHire("developer", "plan-q7-b-end", key, () -> { });
        endHire("plan-q7-b-end");
        heldHire("pm", "plan-q7-b-lead", key, () -> { });
        inboxOf("plan-q7-b-lead");
        HireRegistry.shared().startedBy("plan-q7-b-lead", key);
        heldHire("developer", "plan-q7-b-child", "plan-q7-b-lead", () -> { });

        Map<String, Object> answer = HireRegistry.shared().askTeam(key, "main", "what are you doing?", 100);

        Map<String, Object> counts = countsOf(answer);
        List<Map<String, Object>> rows = allRows(answer.get("team"));
        assertAll(
            () -> assertEquals(5, rows.size(), "the child row is nested under its lead: " + answer),
            () -> assertEquals("waiting", stateOf(rows, "plan-q7-b-wait"), String.valueOf(rows)),
            () -> assertEquals("ended", stateOf(rows, "plan-q7-b-end"), String.valueOf(rows)),
            () -> assertEquals(5, ((Number) counts.get("hires")).intValue(), String.valueOf(counts)),
            () -> assertEquals(3, ((Number) counts.get("working")).intValue(), String.valueOf(counts)),
            () -> assertEquals(1, ((Number) counts.get("waiting")).intValue(), String.valueOf(counts)),
            () -> assertEquals(1, ((Number) counts.get("ended")).intValue(), String.valueOf(counts)),
            () -> assertCountsAreTheRows(answer));
    }

    @Test
    @DisplayName("28hb-155 (c): the counts are the rows of the answer also when one hire ends and another starts waiting while the answer is built")
    void theCountsAreTheRowsOfATeamThatChangesWhileTheAnswerIsBuilt() throws Exception {
        String key = "q7-key-c";
        heldHire("pm", "plan-q7-c-lead", key, () -> { });
        heldHire("developer", "plan-q7-c-late", key, () -> { });
        heldHire("developer", "plan-q7-c-gone", key, () -> { });
        HireRegistry.shared().noteTestResult("plan-q7-c-lead", 10, 7, 3);

        Map<String, Object> answer = askWhileTheLeadAnswers(key, "plan-q7-c-lead", "the tests are green, I am done", () -> {
            onHire("plan-q7-c-late", () -> HireRegistry.shared().nowWaiting());
            endHire("plan-q7-c-gone");
        });

        Map<String, Object> counts = countsOf(answer);
        List<Map<String, Object>> rows = allRows(answer.get("team"));
        assertAll(
            () -> assertEquals("working", stateOf(rows, "plan-q7-c-late"), "the state as of the ask: " + rows),
            () -> assertEquals("working", stateOf(rows, "plan-q7-c-gone"), "the state as of the ask: " + rows),
            () -> assertEquals(3, ((Number) counts.get("hires")).intValue(), String.valueOf(counts)),
            () -> assertEquals(3, ((Number) counts.get("working")).intValue(), String.valueOf(counts)),
            () -> assertEquals(0, ((Number) counts.get("waiting")).intValue(), String.valueOf(counts)),
            () -> assertEquals(1, ((Number) counts.get("ownWords")).intValue(), String.valueOf(counts)),
            () -> assertEquals(2, ((Number) counts.get("fromFacts")).intValue(), String.valueOf(counts)),
            () -> assertEquals(1, ((Number) counts.get("claimsNotBacked")).intValue(), String.valueOf(counts)),
            () -> assertCountsAreTheRows(answer));
    }

    @Test
    @DisplayName("K5 (Q4 a): a hire whose state changes while the ask waits for another row is read at one instant: the row's state and its facts.state agree")
    @SuppressWarnings("unchecked")
    void aHireThatChangesWhileTheAskWaitsIsReadAtOneInstant() throws Exception {
        heldHire("pm", "plan-k5-lead", "k5-key", () -> { });
        heldHire("developer", "plan-k5-later", "k5-key", () -> { });

        Map<String, Object> answer = askWhileTheLeadAnswers("k5-key", "plan-k5-lead", "I am working",
            () -> onHire("plan-k5-later", () -> HireRegistry.shared().nowWaiting()));

        Map<String, Object> row = rowOf(answer, "plan-k5-later");
        Map<String, Object> facts = (Map<String, Object>) row.get("facts");
        assertAll(
            () -> assertEquals("working", row.get("state"), "the state as of the ask: " + row),
            () -> assertTrue(String.valueOf(facts.get("state")).startsWith(String.valueOf(row.get("state"))),
                "the row's state " + row.get("state") + " and its facts.state " + facts.get("state") + " are one reading of one instant: " + row));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> countsOf(Map<String, Object> answer) {
        return (Map<String, Object>) answer.get("counts");
    }

    private static String stateOf(List<Map<String, Object>> rows, String planId) {
        return rows.stream().filter(row -> planId.equals(row.get("planId"))).map(row -> String.valueOf(row.get("state"))).findFirst()
            .orElseThrow(() -> new AssertionError("no row for " + planId + " in " + rows));
    }
}
