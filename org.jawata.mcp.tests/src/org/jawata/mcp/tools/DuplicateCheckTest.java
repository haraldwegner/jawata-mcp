package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.knowledge.ExperienceStore;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28f Stage 8 D3 — IS THIS JOB ALREADY DONE?
 *
 * <p>The engine half of the duplicate gate. The gate judges; this is what it asks. The
 * question is put BY MEANING, which is the only way it can work: a re-derived job is by
 * definition the one whose name and structure differ from the original, so a name-equality
 * check would find only the duplicates that were never a problem.</p>
 *
 * <p>It loads NO project, and that is asserted rather than incidental. The gate fires on a
 * hook, at a moment when a resident may well have nothing loaded and the file being written
 * may not exist yet — so the verb has to answer anyway, and has to SAY that it could not
 * subtract what the file already declares instead of quietly treating that as nothing.</p>
 */
class DuplicateCheckTest {

    private static final String OWNER = "com.example.SourceScan#parse";

    /**
     * A SECOND job, so the ranking has to CHOOSE — without it nothing here could fail.
     *
     * <p>With one job recorded, rank one is that job whatever question is asked, so every
     * assertion naming it was true of any ranking at all, including one that read no
     * comment and no name. The class claims the lane is asked BY MEANING and that claim
     * was carried entirely by its own prose.</p>
     */
    private static final String ROUNDER = "com.example.Money#round";

    private ExperienceStore store;
    private ExperienceTool tool;
    private ObjectMapper json;

    @BeforeEach
    void setUp() {
        store = H2ExperienceStore.open(null);
        tool = new ExperienceTool(() -> null, store);
        json = new ObjectMapper();
        recordJob(OWNER,
            "Parse a compilation unit with binding resolution and answer the syntax tree.");
        recordJob(ROUNDER,
            "Round a monetary amount to the nearest cent, half up.");
    }

    @AfterEach
    void tearDown() {
        if (store != null) {
            store.close();
        }
    }

    private void recordJob(String symbol, String summary) {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "record");
        a.put("type", "job");
        a.put("symbol", symbol);
        a.put("summary", summary);
        assertTrue(tool.execute(a).isSuccess(), "the job must be recordable");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> check(String filePath, String draft) {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "duplicate_check");
        if (filePath != null) {
            a.put("filePath", filePath);
        }
        a.put("draft", draft);
        ToolResponse r = tool.execute(a);
        assertTrue(r.isSuccess(), "duplicate_check must answer — refused with: "
            + (r.getError() != null
                ? r.getError().getCode() + " / " + r.getError().getMessage()
                : "(no error info)"));
        return (Map<String, Object>) r.getData();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> nominees(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("nominees");
    }

    @Test
    @DisplayName("a draft re-deriving a known job is nominated, and the job is NAMED")
    void aDraftReDerivingAKnownJobIsNominated() {
        Map<String, Object> data = check("/p/src/Other.java", """
            /** Parses a compilation unit, resolving bindings, and returns the syntax tree. */
            private static Tree buildSyntaxTree(Source source) {
                return null;
            }
            """);
        List<Map<String, Object>> hits = nominees(data);
        assertFalse(hits.isEmpty(),
            "the draft says in its own comment that it parses a compilation unit and"
                + " resolves bindings, which is the recorded job in meaning and not in"
                + " name — if this is silent the gate has nothing to show: " + data);
        assertEquals(OWNER, hits.get(0).get("location"),
            "and a nominee must carry a LIVE LOCATION, because 'something like this exists'"
                + " with no address is the half of the answer that helps nobody: " + hits);
        assertEquals("buildSyntaxTree", hits.get(0).get("method"),
            "named by the DRAFT's method, which is what the agent is about to write: " + hits);
    }

    /**
     * THE LIMIT, PINNED — and this test replaces one that asserted the opposite.
     *
     * <p>It was written as "a genuinely new job proceeds with nothing matched", and it
     * FAILED: a draft that rounds money nominated the source-parsing job. That is not a bug
     * in the ranking, it is the ranking working as specified — nomination applies no score
     * threshold, because Stage 0 measured that this corpus admits none, so rank one is
     * always something.</p>
     *
     * <p>So the honest claim is the narrower one, and it is asserted here rather than left
     * in prose: the answer NOMINATES and does not match, it says so in its own payload, and
     * a caller that denied a write on rank alone would deny every write. A test asserting
     * discrimination that does not exist would have been the comfortable thing to keep and
     * would have shipped a gate nobody could work with.</p>
     */
    /** Anchors that answer for a loaded workspace: a symbol is gone when the workspace does not hold it, and the question can be answered. */
    private static org.jawata.spi.lang.SymbolAnchors workspaceHolding(java.util.Set<String> held) {
        return new org.jawata.spi.lang.SymbolAnchors() {
            @Override
            public java.util.Optional<String> anchorFor(String freeText) {
                return java.util.Optional.empty();
            }

            @Override
            public Map<String, Object> pointer(String symbol) {
                return held.contains(symbol) ? Map.of("symbol", symbol, "resolved", true) : Map.of("symbol", symbol, "stale", true);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> checkWith(ExperienceTool asked, String draft) {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "duplicate_check");
        a.put("filePath", "/sandbox/src/Other.java");
        a.put("draft", draft);
        ToolResponse r = asked.execute(a);
        assertTrue(r.isSuccess(), "duplicate_check must answer: " + r.getError());
        return (Map<String, Object>) r.getData();
    }

    @Test
    @DisplayName("row 28h-C27-21: a nominee whose job is anchored in code the loaded workspace does not hold is skipped and COUNTED; one the workspace holds, or one nobody can check, is kept")
    void aNomineeFromAnotherCodebaseIsSkippedAndCounted() {
        String draft = """
            /** Parses a compilation unit, resolving bindings, and returns the syntax tree. */
            private static Tree buildSyntaxTree(Source source) {
                return null;
            }
            """;
        ExperienceTool elsewhere = ExperienceTool.withAnchors(() -> null, store, () -> List.of(), () -> workspaceHolding(java.util.Set.of("sandbox.Other#run")));
        ExperienceTool here = ExperienceTool.withAnchors(() -> null, store, () -> List.of(), () -> workspaceHolding(java.util.Set.of(OWNER, ROUNDER)));

        Map<String, Object> notHeld = checkWith(elsewhere, draft);
        Map<String, Object> held = checkWith(here, draft);
        Map<String, Object> unknown = check("/sandbox/src/Other.java", draft);

        assertAll(
            () -> assertTrue(nominees(notHeld).isEmpty(), "a job of code this workspace does not hold was offered to a developer who cannot open it: " + notHeld),
            () -> assertEquals(2, notHeld.get("nomineesOutsideWorkspace"), "and the skipping of both recorded jobs was not said: " + notHeld),
            () -> assertEquals(OWNER, nominees(held).get(0).get("location"), "CONTROL: a job the workspace holds was dropped: " + held),
            () -> assertEquals(0, held.get("nomineesOutsideWorkspace"), "nothing was outside here: " + held),
            () -> assertFalse(nominees(unknown).isEmpty(), "no answer is not an answer of absence, so an unanswerable anchor keeps its nominee: " + unknown));
    }

    @Test
    @DisplayName("the answer is an ORDERING and says so — rank one is not evidence")
    void theAnswerIsAnOrderingAndSaysSo() {
        // Unrelated to BOTH recorded jobs, deliberately. It used to be a money-rounding
        // draft, which stopped being unrelated the moment a money-rounding job was recorded
        // to give the ranking something to choose between — so the fixture moved with it
        // rather than the sentence being left standing over an input that had changed
        // meaning underneath it.
        Map<String, Object> data = check("/p/src/Other.java", """
            /** Draws a progress bar of the given width into the terminal. */
            private static String progressBar(int width) {
                return "";
            }
            """);
        assertEquals(List.of("progressBar"), data.get("asked"),
            "the verb must have asked about this method at all: " + data);
        assertFalse(nominees(data).isEmpty(),
            "and rank one comes back even for a draft with nothing to do with EITHER stored"
                + " job — this is the MEASURED fact that makes the label below load-bearing"
                + " rather than a caveat: " + data);
        assertTrue(String.valueOf(data.get("ranking")).contains("NOMINEES, not matches"),
            "so the payload must say what it is handing over. A caller reading this as a"
                + " match would deny every write, which is how a gate is worked around"
                + " within a day: " + data);
    }

    /**
     * THE DISCRIMINATOR: the question is the COMMENT, not the name.
     *
     * <p>The draft is built so the two disagree. Its name, {@code parseFigure}, is lexically
     * the parsing job; its comment is the rounding job, word for word. So whichever of the
     * two the verb actually asks with decides which job ranks first, and the two answers are
     * different rows — which is the only shape that can tell them apart.</p>
     *
     * <p>This is what the class's "asked BY MEANING" claim rests on. Every other assertion
     * here names a job while only one job existed, so it held for any ranking whatsoever,
     * including one reading neither the name nor the comment.</p>
     */
    @Test
    @DisplayName("the COMMENT decides, against a name pointing at the other job")
    void theCommentDecidesAgainstTheName() {
        Map<String, Object> data = check("/p/src/Other.java", """
            /** Rounds a monetary amount to the nearest cent, half up. */
            private static long parseFigure(long micros) {
                return micros;
            }
            """);
        List<Map<String, Object>> hits = nominees(data);
        assertFalse(hits.isEmpty(), "the lane must answer at all: " + data);
        assertEquals(ROUNDER, hits.get(0).get("location"),
            "the draft is NAMED like the parsing job and its comment IS the rounding job."
                + " Rank one must be the rounding job, because the comment is what carries"
                + " the intent and the name carries nothing — a name-only question would"
                + " put " + OWNER + " here and this is the assertion that would catch it: "
                + hits);
    }

    @Test
    @DisplayName("N2(a): a draft that only CALLS a method declares nothing and is nominated for nothing")
    void aCallStatementIsNotADeclaredMethod() {
        recordJob("com.example.Writer#writtenAsAClass",
            "Writes the class file of a type as a class.");
        Map<String, Object> data = check("/p/src/Other.java", "writtenAsAClass(x);\n");
        Object nominees = data.get("nominees");
        assertAll(
            () -> assertEquals(0, data.get("draftMethods"),
                "a call statement was read as a declared method: " + data),
            () -> assertTrue(nominees == null || ((List<?>) nominees).isEmpty(),
                "a call was nominated for a near twin of a method it does not declare: " + data));
    }

    @Test
    @DisplayName("28hb-105 shape 1: a draft assigning a call's result (x = writtenAsAClass(y);) declares no method")
    void anAssignedCallIsNotADeclaredMethod() {
        recordJob("com.example.Writer#writtenAsAClass",
            "Writes the class file of a type as a class.");
        Map<String, Object> data = check("/p/src/Other.java", "x = writtenAsAClass(y);\n");
        Object nominees = data.get("nominees");
        assertAll(
            () -> assertEquals(0, data.get("draftMethods"),
                "an assignment of a call was read as a declared method: " + data),
            () -> assertTrue(nominees == null || ((List<?>) nominees).isEmpty(),
                "an assigned call was nominated for a method it does not declare: " + data));
    }

    @Test
    @DisplayName("28hb-105 shape 2: a draft returning a call's result (return writtenAsAClass(y);) declares no method")
    void aReturnedCallIsNotADeclaredMethod() {
        recordJob("com.example.Writer#writtenAsAClass",
            "Writes the class file of a type as a class.");
        Map<String, Object> data = check("/p/src/Other.java", "return writtenAsAClass(y);\n");
        Object nominees = data.get("nominees");
        assertAll(
            () -> assertEquals(0, data.get("draftMethods"),
                "a returned call was read as a declared method: " + data),
            () -> assertTrue(nominees == null || ((List<?>) nominees).isEmpty(),
                "a returned call was nominated for a method it does not declare: " + data));
    }

    @Test
    @DisplayName("28hb-105 shape 3: a draft calling a method on this (this.writtenAsAClass(y);) declares no method")
    void aCallOnThisIsNotADeclaredMethod() {
        recordJob("com.example.Writer#writtenAsAClass",
            "Writes the class file of a type as a class.");
        Map<String, Object> data = check("/p/src/Other.java", "this.writtenAsAClass(y);\n");
        Object nominees = data.get("nominees");
        assertAll(
            () -> assertEquals(0, data.get("draftMethods"),
                "a call on this was read as a declared method: " + data),
            () -> assertTrue(nominees == null || ((List<?>) nominees).isEmpty(),
                "a call on this was nominated for a method it does not declare: " + data));
    }

    @Test
    @DisplayName("N2(b): CONTROL: a draft that DECLARES a method is still read and nominated")
    void aDeclaredMethodIsStillNominated() {
        recordJob("com.example.Writer#writtenAsAClass",
            "Writes the class file of a type as a class.");
        Map<String, Object> data = check("/p/src/Other.java",
            "void writtenAsAClass(int x) { }\n");
        assertAll(
            () -> assertEquals(1, data.get("draftMethods"),
                "the declared method must be read: " + data),
            () -> assertFalse(nominees(data).isEmpty(),
                "and it must reach the lane: " + data));
    }

    @Test
    @DisplayName("N2(c): a call statement beside a declared method yields only the declared method")
    void aCallBesideADeclaredMethodYieldsOnlyTheDeclaration() {
        Map<String, Object> data = check("/p/src/Other.java",
            "writtenAsAClass(x);\nvoid declared(int x) { }\n");
        assertAll(
            () -> assertEquals(1, data.get("draftMethods"),
                "only the declared method may be counted: " + data),
            () -> assertEquals(List.of("declared"), data.get("asked"),
                "and only it may be asked about: " + data));
    }

    @Test
    @DisplayName("an Edit adding a method inside a class body is seen")
    void anEditFragmentIsSeen() {
        // What an `Edit` carries is a FRAGMENT — a method with no class around it, which
        // is not a compilation unit and does not parse as one. If this were missed, the
        // commonest way a re-derived job actually arrives would walk straight past.
        Map<String, Object> data = check("/p/src/Other.java",
            "    /** Parses a compilation unit and resolves its bindings. */\n"
                + "    private static Tree freshTree(Source source) { return null; }\n");
        assertEquals(1, data.get("draftMethods"),
            "the fragment declares one method and it must be read: " + data);
        assertFalse(nominees(data).isEmpty(),
            "and it must reach the lane like any other draft: " + data);
    }

    @Test
    @DisplayName("28h z106 z123: a method the edit already held, an override and a test method are not asked about, and the answer says why")
    @SuppressWarnings("unchecked")
    void onlyWhatTheWriteAddsIsAsked() {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "duplicate_check");
        a.put("filePath", "/p/src/OtherTest.java");
        a.put("replacing", "@Test\nvoid readsTheTree() {\n    assertEquals(1, 1);\n}\n");
        a.put("draft", """
            void readsTheTree() {
                assertEquals(1, 2);
            }

            @org.junit.jupiter.api.Test
            void parsesTheSyntaxTree() {
            }

            @Override
            public Tree buildSyntaxTree(Source source) {
                return null;
            }

            /** Rounds a monetary amount to the nearest cent, half up. */
            private static long cents(long micros) {
                return micros;
            }
            """);
        ToolResponse r = tool.execute(a);
        assertTrue(r.isSuccess(), "duplicate_check must answer: " + r.getError());
        Map<String, Object> data = (Map<String, Object>) r.getData();

        assertAll(
            () -> assertEquals(List.of("cents"), data.get("asked"), "CONTROL and THE CLAIM: only the new production method is asked: " + data),
            () -> assertEquals(List.of("readsTheTree: already in the text the edit replaces", "parsesTheSyntaxTree: a test method",
                "buildSyntaxTree: an override, whose job is the supertype's"), data.get("notAsked"), "the answer must say what it left out: " + data));
    }

    @Test
    @DisplayName("what could not be checked is SAID, never left to read as nothing")
    void whatCouldNotBeCheckedIsSaid() {
        Map<String, Object> data = check("/p/src/Other.java", "void alpha() {}");
        assertEquals(false, data.get("existingKnown"),
            "no project is loaded here, so the file's existing members could not be"
                + " subtracted: " + data);
        assertTrue(String.valueOf(data.get("existingUnknownWhy")).contains("treated as new"),
            "and the answer must say what that DID, because a caller reading an empty"
                + " `matches` has to tell 'nothing like this exists' from 'I could not"
                + " check' — the distinction this sprint exists to end: " + data);
    }

    @Test
    @DisplayName("a draft with no draft text is refused rather than answered with nothing")
    void anEmptyDraftIsRefused() {
        ObjectNode a = json.createObjectNode();
        a.put("kind", "duplicate_check");
        a.put("filePath", "/p/A.java");
        ToolResponse r = tool.execute(a);
        assertFalse(r.isSuccess(),
            "an empty answer here would read as 'nothing is duplicated', which is the one"
                + " thing a gate must not conclude from a question it never asked: "
                + r.getData());
    }

    @Test
    @DisplayName("the kind is published, so a caller can actually ask for it")
    @SuppressWarnings("unchecked")
    void theKindIsPublished() {
        Map<String, Object> schema = tool.getInputSchema();
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        Map<String, Object> kind = (Map<String, Object>) properties.get("kind");
        List<String> published = (List<String>) kind.get("enum");
        assertTrue(published.contains("duplicate_check"),
            "a verb dispatched but not published is reachable by nobody who reads the"
                + " schema — this tool's own record says that shipped once and only a"
                + " dogfood run found it: " + published);
    }
}
