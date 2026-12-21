package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h D57 (d): a hire answers at once and its result reaches the lead only as this report, so what the engine found about a worker's steps
 * against its instructions must be in the report, or the observer's correction never reaches the lead that issued the instructions.
 */
class HireReportTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static String reportOf(String answerJson) throws Exception {
        JsonNode answer = JSON.readTree(answerJson);
        return HireReport.of(new HireRegistry.Event("finished", "plan-1", "Dora", "developer", "brief", "plan-ce", answer), List.of());
    }

    @Test
    @DisplayName("28h-bugfixes H8 (b): the report of a hire whose test check failed names the failing tests under that check")
    void aFailedTestCheckNamesItsTestsInTheReport() throws Exception {
        String report = reportOf("""
            {"cleanExit": true, "answer": "done", "stepsPassed": 0, "stepsDeclared": 1,
             "gates": [{"tool": "run_tests", "answered": true, "errorCount": 2,
                        "failures": "a.FirstTest#adds: expected: <2> but was: <3>\\na.SecondTest#subtracts"}]}
            """);

        assertTrue(report.contains("failing: a.FirstTest#adds: expected: <2> but was: <3>"), report);
        assertTrue(report.contains("failing: a.SecondTest#subtracts"), report);
    }

    @Test
    @DisplayName("D57 (d): the report of a worker's hire says how many instructions ran as written, and carries each correction with its instruction's number and each step nobody judged")
    void aWorkersReportCarriesItsInstructionScore() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"done","instructionScore":{"computable":true,"instructionsIssued":2,"ranAsWritten":1,
             "notAsWritten":["instruction 2: called rename_symbol, not with the arguments written"],
             "observer":{"flagged":[{"instruction":2,"why":"other arguments"}],
                         "corrections":[{"instruction":2,"text":"you renamed to the wrong name at call #1"}],
                         "unjudged":[]}}}
            """);

        assertAll(
            () -> assertTrue(report.contains("1 of 2 ran as written"), report),
            () -> assertTrue(report.contains("instruction 2: called rename_symbol, not with the arguments written"), report),
            () -> assertTrue(report.contains("Correction for instruction 2: you renamed to the wrong name at call #1"), report));
    }

    @Test
    @DisplayName("D57 (d): a deviating step the observer could not judge is named in the report as unjudged, never dropped")
    void anUnjudgedStepIsNamedInTheReport() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"done","instructionScore":{"computable":true,"instructionsIssued":1,"ranAsWritten":0,
             "notAsWritten":["instruction 1: not called"],
             "observer":{"flagged":[{"instruction":1,"why":"not called"}],"corrections":[],
                         "unjudged":[{"instruction":1,"why":"not called"}]}}}
            """);

        assertTrue(report.contains("Not judged, instruction 1: not called"), report);
    }

    @Test
    @DisplayName("D57 (d): a score that could not be computed says why in the report")
    void aScoreThatCouldNotBeComputedSaysWhy() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"done","instructionScore":{"computable":false,"because":"the issuer's answer carried no INSTRUCTION block"}}
            """);

        assertTrue(report.contains("not computable: the issuer's answer carried no INSTRUCTION block"), report);
    }

    @Test
    @DisplayName("28h Stage 27 (z2): the report of a lead says what it wrote with its own editor outside the documents, with the observer's correction, and names a write nobody judged")
    void aLeadsOwnWritesAreInItsReport() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"done","ownWrites":{
             "flagged":[{"instruction":0,"why":"Edit on /w/Foo.java"},{"instruction":0,"why":"Write on /w/a.rs"}],
             "corrections":[{"instruction":0,"text":"you edited Foo.java yourself; hire the chief engineer"}],
             "unjudged":[{"instruction":0,"why":"Write on /w/a.rs"}]}}
            """);

        assertAll(
            () -> assertTrue(report.contains("Own write, correction: you edited Foo.java yourself; hire the chief engineer"), report),
            () -> assertTrue(report.contains("Own write, not judged: Write on /w/a.rs"), report));
    }

    @Test
    @DisplayName("28h Stage 27 (z2), the control: a lead that wrote no file of its own gets no own-write lines")
    void aLeadWithNoOwnWritesGetsNoOwnWriteLines() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"planned\"}");

        assertFalse(report.contains("Own write"), report);
    }

    @Test
    @DisplayName("28h-bugfixes H30 (replacing z208): the text every hired brain is given tells it to end its turn while its background command runs, since the command's end comes back to it as a new turn")
    void theAskTellsAHireToEndItsTurnWhileItsBackgroundCommandRuns() {
        assertAll(
            () -> assertTrue(HireReport.ASK.contains("end your turn; the end of the command comes back to you as a new turn"), HireReport.ASK),
            () -> assertTrue(HireReport.ASK.contains("Do not wait for it inside your turn"), HireReport.ASK),
            () -> assertFalse(HireReport.ASK.contains("does not wake you"), "the old z208 sentence is still there: " + HireReport.ASK));
    }

    @Test
    @DisplayName("D57 (d), the control: a hire with no instruction score gets no instruction lines")
    void aHireWithNoScoreGetsNoInstructionLines() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: PROBE OK\"}");

        assertAll(
            () -> assertTrue(report.contains("Report: PROBE OK"), report),
            () -> assertFalse(report.contains("Instructions:"), report));
    }

    @Test
    @DisplayName("28h z52: a lead is told the worker's REPORT section and where the record is, never the rest of the answer")
    void aReportCarriesTheWorkersOwnSectionAndNotTheRestOfItsAnswer() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"record":"/tmp/records/a1/proposal.md",
             "answer":"I read A.java and rewrote the loop line by line, as follows\\n\\n## REPORT\\nRenamed total to sum. Open: nothing.",
             "changes":[{"path":"A.java","oldText":"int total;","newText":"int sum;"}]}
            """);

        assertAll(
            () -> assertTrue(report.contains("Report: Renamed total to sum. Open: nothing."), report),
            () -> assertTrue(report.contains("Record: /tmp/records/a1/proposal.md"), report),
            () -> assertFalse(report.contains("line by line"), "the working-out of the level below went up: " + report),
            () -> assertFalse(report.contains("int total;"), "the changed text went up: " + report));
    }

    @Test
    @DisplayName("28h z136: a lead's report says the one total of money, time and tokens under it, and how many brains published no figure")
    void aReportCarriesTheTotalUnderTheLead() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"REPORT: done","below":
             {"hires":3,"costUsd":0.75,"withoutCost":1,"elapsedMs":80000,"tokens":3000,"withoutTokens":0}}
            """);

        assertTrue(report.contains("Under it: 3 hires, 0.75 USD (1 with no money figure), 80 s, 3000 tokens"), report);
    }

    @Test
    @DisplayName("28h z137: a lead's report says which attempt at the task a hire was and where the work goes when returns stay useless; a first attempt of a seat that goes nowhere says neither")
    void aReportSaysTheAttemptAndWhereTheWorkGoes() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"REPORT: done","attempt":2,"escalatesTo":"senior-developer"}
            """);
        String plain = reportOf("""
            {"cleanExit":true,"answer":"REPORT: done"}
            """);

        assertAll(
            () -> assertTrue(report.contains("Attempt 2 at this task"), report),
            () -> assertTrue(report.contains("If its returns stay useless, the work goes to: senior-developer"), report),
            () -> assertFalse(plain.contains("Attempt ") || plain.contains("stay useless"), "CONTROL: " + plain));
    }

    @Test
    @DisplayName("28h z136: the registry adds up what ended hires used under their lead, their own and what they carried from below")
    void theRegistryAddsUpWhatWasUsedUnderALead() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        endedUnder(hires, "z136-sum-lead", "z136-sum-a", "{\"plan\":\"z136-sum-a\",\"costUsd\":0.25,\"tokens\":{\"spent\":100},"
            + "\"journalRow\":{\"detail\":{\"elapsedMs\":1000}}}");
        endedUnder(hires, "z136-sum-lead", "z136-sum-b", "{\"plan\":\"z136-sum-b\",\"costUsd\":\"NOT PUBLISHED BY THIS BRAIN\","
            + "\"below\":{\"hires\":1,\"costUsd\":0.5,\"withoutCost\":0,\"elapsedMs\":2000,\"tokens\":200,\"withoutTokens\":0}}");

        HireTotals total = hires.usedUnder("z136-sum-lead").orElseThrow();

        assertAll(
            () -> assertTrue(total.hires() == 3, "hires: " + total),
            () -> assertTrue(total.costUsd() == 0.75, "money: " + total),
            () -> assertTrue(total.withoutCost() == 1, "no money figure: " + total),
            () -> assertTrue(total.elapsedMs() == 3000, "time: " + total),
            () -> assertTrue(total.tokens() == 300 && total.withoutTokens() == 1, "tokens: " + total),
            () -> assertTrue(hires.usedUnder("z136-sum-nobody").isEmpty(), "a lead with no ended hire was given a total"));
    }

    /** One background hire of this lead, begun, given its plan and recorded as ended with this answer. */
    private static void endedUnder(HireRegistry hires, String lead, String plan, String answer) throws Exception {
        hires.nextHireIsBackground();
        try (HireRegistry.Registration running = hires.begin("developer", plan, "", lead, Optional.empty())) {
            hires.planOpened(plan);
        }
        hires.record("developer", plan, JSON.readTree(answer));
    }

    @Test
    @DisplayName("28hb-16 T1: three hires begun and ended one after the other under one lead are counted as started 3 with at most 1 at once")
    void threeHiresOneAfterTheOtherAreStartedThreePeakOne() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        String lead = "28hb16-t1-lead";
        endedUnder(hires, lead, "28hb16-t1-a", "{\"plan\":\"28hb16-t1-a\"}");
        endedUnder(hires, lead, "28hb16-t1-b", "{\"plan\":\"28hb16-t1-b\"}");
        endedUnder(hires, lead, "28hb16-t1-c", "{\"plan\":\"28hb16-t1-c\"}");

        HireTotals total = hires.usedUnder(lead).orElseThrow();

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals(3, total.asMap().get("started"), "started: " + total),
            () -> org.junit.jupiter.api.Assertions.assertEquals(1, total.asMap().get("peakAtOnce"), "peak: " + total),
            () -> org.junit.jupiter.api.Assertions.assertEquals(3, total.hires(), "ended: " + total));
    }

    @Test
    @DisplayName("28hb-16 T2: two hires of one lead begun before either ended are counted as started 2 with 2 at once")
    void twoHiresRunningTogetherArePeakTwo() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        String lead = "28hb16-t2-lead";
        hires.nextHireIsBackground();
        try (HireRegistry.Registration first = hires.begin("developer", "28hb16-t2-a", "", lead, Optional.empty())) {
            hires.planOpened("28hb16-t2-a");
            hires.nextHireIsBackground();
            try (HireRegistry.Registration second = hires.begin("developer", "28hb16-t2-b", "", lead, Optional.empty())) {
                hires.planOpened("28hb16-t2-b");
            }
        }
        hires.record("developer", "28hb16-t2-a", JSON.readTree("{\"plan\":\"28hb16-t2-a\"}"));
        hires.record("developer", "28hb16-t2-b", JSON.readTree("{\"plan\":\"28hb16-t2-b\"}"));

        HireTotals total = hires.usedUnder(lead).orElseThrow();

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals(2, total.asMap().get("started"), "started: " + total),
            () -> org.junit.jupiter.api.Assertions.assertEquals(2, total.asMap().get("peakAtOnce"), "peak: " + total));
    }

    @Test
    @DisplayName("28hb-16 T3, the control: a hire of another lead changes neither figure of the first lead, and shows its own")
    void aHireOfAnotherLeadIsNotCounted() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        endedUnder(hires, "28hb16-t3-lead", "28hb16-t3-a", "{\"plan\":\"28hb16-t3-a\"}");
        endedUnder(hires, "28hb16-t3-other", "28hb16-t3-b", "{\"plan\":\"28hb16-t3-b\"}");

        HireTotals first = hires.usedUnder("28hb16-t3-lead").orElseThrow();
        HireTotals other = hires.usedUnder("28hb16-t3-other").orElseThrow();

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals(1, first.asMap().get("started"), "first started: " + first),
            () -> org.junit.jupiter.api.Assertions.assertEquals(1, first.asMap().get("peakAtOnce"), "first peak: " + first),
            () -> org.junit.jupiter.api.Assertions.assertEquals(1, other.asMap().get("started"), "other started: " + other),
            () -> org.junit.jupiter.api.Assertions.assertEquals(1, other.asMap().get("peakAtOnce"), "other peak: " + other));
    }

    @Test
    @DisplayName("28hb-16 T4: a lead with one hire begun and still running is answered with started 1, peak 1 and no ended hire")
    void aRunningHireIsStartedButNotEnded() {
        HireRegistry hires = HireRegistry.shared();
        String lead = "28hb16-t4-lead";
        try (HireRegistry.Registration running = hires.begin("developer", "28hb16-t4-a", "", lead, Optional.empty())) {
            Optional<HireTotals> used = hires.usedUnder(lead);

            assertTrue(used.isPresent(), "a lead with a running hire was given no figures");
            HireTotals total = used.get();
            assertAll(
                () -> org.junit.jupiter.api.Assertions.assertEquals(1, total.asMap().get("started"), "started: " + total),
                () -> org.junit.jupiter.api.Assertions.assertEquals(1, total.asMap().get("peakAtOnce"), "peak: " + total),
                () -> org.junit.jupiter.api.Assertions.assertEquals(0, total.hires(), "ended: " + total));
        }
    }

    @Test
    @DisplayName("28h z52: a worker that wrote no REPORT section is reported as such, with its record, and its answer does not go up")
    void anAnswerWithNoReportSectionDoesNotGoUp() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"record\":\"/tmp/records/a2/proposal.md\",\"answer\":\"first I looked at the tree, then\"}");

        assertAll(
            () -> assertTrue(report.contains("Report: no REPORT section was written; the whole answer is in the record"), report),
            () -> assertTrue(report.contains("Record: /tmp/records/a2/proposal.md"), report),
            () -> assertFalse(report.contains("first I looked"), report));
    }

    @Test
    @DisplayName("28h z136: a report says the money, time, tokens and number of files, and 'no figure' where there is none, never zero")
    void aReportCarriesItsFigures() throws Exception {
        String told = reportOf("""
            {"cleanExit":true,"answer":"REPORT: done","costUsd":0.25,"tokens":{"spent":1200},"changedFileCount":3,
             "journalRow":{"detail":{"elapsedMs":42000}}}
            """);
        String untold = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"costUsd\":\"NOT PUBLISHED BY THIS BRAIN\"}");

        assertAll(
            () -> assertTrue(told.contains("Money: 0.25 USD"), told),
            () -> assertTrue(told.contains("Time: 42 s"), told),
            () -> assertTrue(told.contains("Tokens: 1200"), told),
            () -> assertTrue(told.contains("Files changed: 3"), told),
            () -> assertTrue(untold.contains("Money: no figure"), untold),
            () -> assertTrue(untold.contains("Time: no figure"), untold),
            () -> assertTrue(untold.contains("Tokens: no figure"), untold),
            () -> assertTrue(untold.contains("Files changed: not measured"), untold));
    }

    @Test
    @DisplayName("28h Stage 28 (f): a report carries each warning of the hire as its own 'Warning: ' line, after the Tokens line")
    void aReportCarriesTheWarningsOfAHire() throws Exception {
        List<String> one = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"warnings\":[\"w1\"]}").lines().toList();
        List<String> two = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"warnings\":[\"w1\",\"w2\"]}").lines().toList();

        assertAll(
            () -> assertTrue(one.contains("Warning: w1"), "no 'Warning: w1' line: " + one),
            () -> assertTrue(one.indexOf("Warning: w1") > one.indexOf(one.stream().filter(l -> l.startsWith("Tokens: ")).findFirst().orElseThrow()),
                "the warning does not come after the Tokens line: " + one),
            () -> assertTrue(two.contains("Warning: w1") && two.contains("Warning: w2"), "both warnings are lines: " + two));
    }

    @Test
    @DisplayName("28h Stage 28 (f): a report of a hire with no warnings, or an empty list of them, has no 'Warning:' line")
    void aReportOfAHireWithNoWarningsHasNoWarningLine() throws Exception {
        String absent = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\"}");
        String empty = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"warnings\":[]}");
        String withOne = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"warnings\":[\"w1\"]}");

        assertAll(
            () -> assertTrue(withOne.contains("Warning: w1"), "the report does not carry a warning it was given: " + withOne),
            () -> assertFalse(absent.contains("Warning:"), absent),
            () -> assertFalse(empty.contains("Warning:"), empty));
    }

    @Test
    @DisplayName("28h Stage 28 (h): a report names the files the hire changed, with their count, and never the changed text")
    void aReportNamesTheFilesTheHireChanged() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"REPORT: done","changedFileCount":2,
             "changedFiles":["org.jawata.mcp/src/A.java","org.jawata.mcp/src/B.java"],
             "changes":[{"path":"org.jawata.mcp/src/A.java","oldText":"SECRET OLD","newText":"int sum;"}]}
            """);

        assertAll(
            () -> assertTrue(report.contains("Files changed: 2 (org.jawata.mcp/src/A.java, org.jawata.mcp/src/B.java)"), report),
            () -> assertFalse(report.contains("SECRET OLD"), "the changed text went up: " + report));
    }

    @Test
    @DisplayName("28hb-156 K9: a corrected hire's changed files stay in the report's changed-files list, and only its Hire block is dropped")
    void aCorrectedHiresFilesStayInTheReportsChangedFiles() throws Exception {
        HireRegistry.Event hireA = new HireRegistry.Event("finished", "plan-a", "Ann", "developer", "brief", "plan-lead",
            JSON.readTree("{\"cleanExit\":true,\"answer\":\"REPORT: useless\",\"changedFiles\":[\"X.java\"]}"));
        HireRegistry.Event hireB = new HireRegistry.Event("finished", "plan-b", "Ben", "developer", "brief", "plan-lead",
            JSON.readTree("{\"cleanExit\":true,\"answer\":\"REPORT: fixed it\",\"fixes\":\"plan-a\",\"changedFiles\":[\"Y.java\"]}"));

        String report = HireReport.ofAll(List.of(hireA, hireB), List.of());

        assertAll(
            () -> assertTrue(report.contains("X.java"), "the changed files of the corrected hire left the report: " + report),
            () -> assertTrue(report.contains("Y.java"), "the changed files of the correcting hire left the report: " + report),
            () -> assertFalse(report.contains("Hire: Ann"), "the corrected hire still holds its Hire block: " + report),
            () -> assertTrue(report.contains("Hire: Ben"), "the correcting hire has no Hire block: " + report));
    }

    @Test
    @DisplayName("28h Stage 28 (h): a hire whose list of changed files is empty gets no 'Files changed' line")
    void aHireWithAnEmptyListOfChangedFilesGetsNoFilesLine() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"changedFiles\":[],\"changedFileCount\":0}");

        assertFalse(report.contains("Files changed: "), report);
    }

    @Test
    @DisplayName("28h Stage 28 (h): a hire with a changed-file count of zero and no list gets no 'Files changed' line")
    void aHireWithAZeroCountAndNoListGetsNoFilesLine() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"changedFileCount\":0}");

        assertFalse(report.contains("Files changed: "), report);
    }

    @Test
    @DisplayName("28h z85: a report carries the progress lines the hire wrote for its lead, and says when it wrote none")
    void aReportCarriesTheHiresProgressLines() throws Exception {
        String told = reportOf("{\"answer\":\"REPORT: done\",\"progressLines\":[\"I will rename it\",\"renamed, compiling\"]}");
        String silent = reportOf("{\"answer\":\"REPORT: done\",\"progressLines\":[]}");

        assertAll(
            () -> assertTrue(told.contains("Progress: I will rename it\nProgress: renamed, compiling"), told),
            () -> assertTrue(silent.contains("Progress: no kick-off line was written"), silent));
    }

    @Test
    @DisplayName("28h z90 (a): a run that exited cleanly with every step passed but answered nothing is failed, not done, and the report says the answer was empty")
    void aCleanRunWithAnEmptyAnswerIsFailed() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"\",\"stepsPassed\":3,\"stepsDeclared\":3}");

        assertAll(
            () -> assertTrue(report.contains("State: not proven, work kept"), report),
            () -> assertTrue(report.contains("Ended because: the answer was empty"), report),
            () -> assertTrue(report.contains("Report: (empty answer)"), report));
    }

    @Test
    @DisplayName("28h z90 (b): a run with fewer steps passed than declared is failed, says so as 'checks: 2 of 3 passed', and lists each gate with its outcome")
    void aRunWithFewerStepsPassedThanDeclaredIsFailedAndListsItsGates() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"I changed it","stepsPassed":2,"stepsDeclared":3,"gates":[
              {"tool":"compile_workspace","errorCount":0,"answered":true},
              {"tool":"get_diagnostics","errorCount":4,"answered":true},
              {"tool":"git","errorCount":0,"answered":false,"notAnsweredBecause":"the brain was stopped before it finished"}]}
            """);

        assertAll(
            () -> assertTrue(report.contains("State: not proven, work kept"), report),
            () -> assertTrue(report.contains("Ended because: checks: 2 of 3 passed"), report),
            () -> assertTrue(report.contains("Checks: 2 of 3 passed"), report),
            () -> assertTrue(report.contains("Gate 1: compile_workspace: passed"), report),
            () -> assertTrue(report.contains("Gate 2: get_diagnostics: failed: 4 error(s)"), report),
            () -> assertTrue(report.contains("Gate 3: git: did not answer: the brain was stopped before it finished"), report));
    }

    @Test
    @DisplayName("28h z90 (c): a run stopped by a ceiling is failed, and the report names the ceiling first and the empty answer after it")
    void aRunStoppedByACeilingNamesTheCeilingFirst() throws Exception {
        String report = reportOf("""
            {"cleanExit":false,"stoppedBy":"tool steps: 61 over the ceiling of 60","exitCode":null,"answer":""}
            """);

        assertAll(
            () -> assertTrue(report.contains("State: not proven, work kept"), report),
            () -> assertTrue(report.contains(
                "Ended because: stopped: tool steps: 61 over the ceiling of 60; the answer was empty"), report));
    }

    @Test
    @DisplayName("28h z90 (d): a brain that exited with a non-zero code without a clean exit is failed and the report gives the code")
    void aBrainThatExitedWithACodeIsFailedWithTheCode() throws Exception {
        String report = reportOf("{\"cleanExit\":false,\"exitCode\":1,\"answer\":\"partial\",\"stepsPassed\":3,\"stepsDeclared\":3}");

        assertAll(
            () -> assertTrue(report.contains("State: not proven, work kept"), report),
            () -> assertTrue(report.contains("Ended because: brain exited with code 1"), report));
    }

    @Test
    @DisplayName("28h z90 (e), the control: a clean run with an answer and every step passed is done, says 'Checks: 3 of 3 passed' and has no 'Ended because' line")
    void aCleanRunWithAnAnswerAndAllStepsPassedIsDone() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"all good\",\"stepsPassed\":3,\"stepsDeclared\":3}");

        assertAll(
            () -> assertTrue(report.contains("State: done"), report),
            () -> assertTrue(report.contains("Checks: 3 of 3 passed"), report),
            () -> assertFalse(report.contains("Ended because"), report));
    }

    @Test
    @DisplayName("28h z90 (f): a run that timed out is failed even when its exit was clean, and the report says it timed out")
    void aRunThatTimedOutIsFailed() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"timedOut\":true,\"answer\":\"late\",\"stepsPassed\":3,\"stepsDeclared\":3}");

        assertAll(
            () -> assertTrue(report.contains("State: not proven, work kept"), report),
            () -> assertTrue(report.contains("Ended because: timed out"), report));
    }

    @Test
    @DisplayName("28h z90 (g): an answer that carries no step counts and no gates is not failed for that, and says the checks were not recorded")
    void anAnswerWithoutStepCountsIsNotFailedForIt() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"fine\"}");

        assertAll(
            () -> assertTrue(report.contains("State: done"), report),
            () -> assertTrue(report.contains("Checks: not recorded in the answer"), report),
            () -> assertFalse(report.contains("Gate 1"), report));
    }

    @Test
    @DisplayName("28h z90 (h): every reason that holds is listed, in the order stopped, timed out, exit code, empty answer, checks")
    void everyReasonThatHoldsIsListedInOrder() throws Exception {
        String report = reportOf("{\"cleanExit\":false,\"timedOut\":true,\"exitCode\":143,\"answer\":\"\",\"stepsPassed\":1,\"stepsDeclared\":2}");

        assertTrue(report.contains(
            "Ended because: timed out; brain exited with code 143; the answer was empty; checks: 1 of 2 passed"), report);
    }

    @Test
    @DisplayName("28h Stage 28 (i) M4: the short answer a lead is told, which is hire_wait's report, carries the planStanding of the hire's answer unchanged")
    void theShortAnswerCarriesThePlanStandingUnchanged() throws Exception {
        JsonNode answer = JSON.readTree("""
            {"cleanExit":true,"answer":"REPORT: done",
             "planStanding":{"passed":1,"total":3,"next":{"index":1,"title":"Compile","tool":"compile_workspace"},
                             "nextCheckpoint":{"index":2,"title":"Review"},"forPerson":["Sign off"],
                             "open":true,"checkpointReached":false,"personNext":false}}
            """);

        org.junit.jupiter.api.Assertions.assertEquals(answer.get("planStanding"), HireReport.shortOf(answer).get("planStanding"));
    }

    @Test
    @DisplayName("2e W16: a hire's report names only the files a write of its own was recorded for; the files that changed in its folder with no such write, and the files other hires changed, are counted and not named")
    void aReportNamesTheHiresOwnFilesAndCountsTheRest() throws Exception {
        String answer = """
            {"cleanExit":true,"answer":"REPORT: done","changedFileCount":3,
             "changedFiles":["src/own.rs","docs/another-track.md","build/out.log"],
             "changedUnrecorded":["docs/another-track.md","build/out.log"],
             "changedByOthers":{"src/theirs.rs":["plan-other"]}}
            """;
        String report = reportOf(answer);
        JsonNode told = HireReport.shortOf(JSON.readTree(answer));
        String onlyItsOwn = reportOf("""
            {"cleanExit":true,"answer":"REPORT: done","changedFileCount":1,"changedFiles":["src/own.rs"]}
            """);
        String noneOfItsOwn = reportOf("""
            {"cleanExit":true,"answer":"REPORT: looked, changed nothing","changedFileCount":2,
             "changedFiles":["docs/another-track.md","build/out.log"],"changedUnrecorded":["docs/another-track.md","build/out.log"]}
            """);

        assertAll(
            () -> assertTrue(report.contains("Files changed: 1 (src/own.rs)\n"), "the hire's own file is not the one named: " + report),
            () -> assertFalse(report.contains("another-track.md") || report.contains("out.log") || report.contains("theirs.rs"),
                "a file the hire did not write is named in its report: " + report),
            () -> assertTrue(report.contains("Also changed in its folder while it ran: 2 with no write of this hire recorded, 1 by other hires"),
                "the files that are not the hire's own are not counted: " + report),
            () -> assertTrue(told.path("changedFiles").size() == 1, "the short answer a lead is told still lists files that are not the hire's own: " + told),
            () -> assertTrue(told.path("changedUnrecordedCount").asInt() == 2, String.valueOf(told)),
            () -> assertTrue(told.path("changedByOthersCount").asInt() == 1, String.valueOf(told)),
            () -> assertFalse(told.has("changedUnrecorded") || told.has("changedByOthers"), "the names of files that are not the hire's own are sent up: " + told),
            () -> assertTrue(onlyItsOwn.contains("Files changed: 1 (src/own.rs)\n") && !onlyItsOwn.contains("Also changed"),
                "CONTROL: a hire with only its own file reads otherwise than before: " + onlyItsOwn),
            () -> assertTrue(noneOfItsOwn.contains("Files changed: none with a write of this hire recorded\n")
                && noneOfItsOwn.contains("Also changed in its folder while it ran: 2 with no write of this hire recorded"),
                "a hire with no file of its own is said to have changed the files of others: " + noneOfItsOwn));
    }

    @Test
    @DisplayName("28h Stage 28 (i) M4: a hire that says it is finished, with a clean exit and every check passed, is still reported as not finished while its plan has open steps")
    void aHireThatSaysItIsFinishedIsReportedAsNotFinishedWhileItsPlanIsOpen() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"I entered the plan.\\n\\nREPORT: all done","stepsPassed":2,"stepsDeclared":2,
             "planStanding":{"passed":1,"total":3,"next":{"index":1,"title":"Compile","tool":"compile_workspace"},
                             "nextCheckpoint":null,"forPerson":[],"open":true,"checkpointReached":false,"personNext":false}}
            """);

        assertAll(
            () -> assertTrue(report.contains("State: done"), report),
            () -> assertTrue(report.contains("Report: all done"), report),
            () -> assertTrue(report.contains("Not finished: the plan has 2 open step(s)"), report));
    }

    /**
     * The planStanding a hire's answer carries for a plan of three checked steps, the third a checkpoint, and two steps of the person, with
     * its first step passed: taken from a real ledger, so the report is read against the shape the ledger writes.
     */
    private static JsonNode theStandingOfAnOpenPlan() {
        org.jawata.mcp.learn.PlanLedger ledger = new org.jawata.mcp.learn.PlanLedger();
        JsonNode none = JSON.createObjectNode();
        org.jawata.mcp.step.PlanId id = ledger.openSprint("sprint", "", List.of(
            new org.jawata.mcp.learn.PlannedStep("Enter", "plan_steps", none, null, false, false),
            new org.jawata.mcp.learn.PlannedStep("Compile", "compile_workspace", none, null, false, false),
            new org.jawata.mcp.learn.PlannedStep("Sign off", null, null, null, false, true),
            new org.jawata.mcp.learn.PlannedStep("Review", "get_diagnostics", none, null, true, false),
            new org.jawata.mcp.learn.PlannedStep("Release", null, null, null, false, true)));
        ledger.ownedBy(id, "pm-1");
        ledger.advanceIfGatePassed(id, new org.jawata.mcp.step.GateOutcome("plan_steps", none, 0, true));
        return JSON.valueToTree(ledger.standingOf("pm-1").orElseThrow().asMap());
    }

    @Test
    @DisplayName("28h Stage 28 (i) M4: a hire whose answer carries the standing of an open plan gets the standing line and the not-finished line, directly after the State line and before the Checks line")
    void aHireWithAnOpenPlanGetsTheStandingLineAndTheNotFinishedLineAfterItsState() {
        com.fasterxml.jackson.databind.node.ObjectNode answer = JSON.createObjectNode().put("cleanExit", true).put("answer", "REPORT: done");
        answer.set("planStanding", theStandingOfAnOpenPlan());
        String report = HireReport.of(new HireRegistry.Event("finished", "plan-1", "Dora", "developer", "brief", "plan-ce", answer), List.of());

        List<String> lines = report.lines().toList();
        int state = lines.indexOf("State: done");
        assertTrue(state >= 0, report);
        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals(
                "Plan standing: 1 of 3 steps passed. Next: 2 Compile (compile_workspace). Next checkpoint: 3 Review. For the person: Sign off; Release.",
                lines.get(state + 1), report),
            () -> org.junit.jupiter.api.Assertions.assertEquals(
                "Not finished: the plan has 2 open step(s); the hire's own claim that it is finished is not the plan's standing.",
                lines.get(state + 2), report),
            () -> assertTrue(lines.get(state + 3).startsWith("Checks: "), report));
    }

    @Test
    @DisplayName("28h Stage 28 (i) M4, the control: a hire whose answer has no planStanding gets neither line, and from its State line on the report is line for line what it was before")
    void aHireWithNoPlanStandingGetsNeitherLine() throws Exception {
        String report = reportOf("{\"cleanExit\":true,\"answer\":\"REPORT: done\"}");

        List<String> lines = report.lines().toList();
        assertFalse(report.contains("Plan standing:"), "a hire with no planStanding was given a standing line");
        assertFalse(report.contains("Not finished:"), "a hire with no planStanding was told its plan is not finished");
        org.junit.jupiter.api.Assertions.assertEquals(
            List.of("State: done", "Checks: not recorded in the answer", "Files changed: not measured", "Money: no figure", "Time: no figure",
                "Tokens: no figure", "Report: done", "Still out for you: nothing"),
            lines.subList(lines.indexOf("State: done"), lines.size()));
    }

    @Test
    @DisplayName("28h Stage 28 (i) M4: a hire whose plan is finished gets the standing line with none for the next step, the next checkpoint and the person, and no not-finished line")
    void aHireWithAFinishedPlanGetsTheStandingLineAndNoNotFinishedLine() throws Exception {
        String report = reportOf("""
            {"cleanExit":true,"answer":"REPORT: done",
             "planStanding":{"passed":3,"total":3,"next":null,"nextCheckpoint":null,"forPerson":[],
                             "open":false,"checkpointReached":false,"personNext":false}}
            """);

        List<String> lines = report.lines().toList();
        int state = lines.indexOf("State: done");
        org.junit.jupiter.api.Assertions.assertEquals(
            "Plan standing: 3 of 3 steps passed. Next: none. Next checkpoint: none. For the person: none.", lines.get(state + 1));
        assertFalse(report.contains("Not finished:"), "a finished plan was reported as not finished");
        org.junit.jupiter.api.Assertions.assertEquals("Checks: not recorded in the answer", lines.get(state + 2));
    }

    @Test
    @DisplayName("F7 (C1.1-3 audit r2): the short report of a hire whose audit write was refused says auditRecorded.ok false and the record's reason; one whose write succeeded says ok true; a hire that has none carries none")
    void aRefusedAuditWriteShowsItsReasonInTheShortReport() throws Exception {
        JsonNode refused = HireReport.shortOf(JSON.readTree(
            "{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"auditRecorded\":{\"ok\":false,\"refused\":\"no project record is known for this chat\"}}"));
        JsonNode written = HireReport.shortOf(JSON.readTree(
            "{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"auditRecorded\":{\"ok\":true,\"refused\":\"\"}}"));
        JsonNode none = HireReport.shortOf(JSON.readTree(
            "{\"cleanExit\":true,\"answer\":\"REPORT: done\"}"));

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals(false, refused.path("auditRecorded").path("ok").asBoolean(true), refused.toString()),
            () -> org.junit.jupiter.api.Assertions.assertEquals("no project record is known for this chat", refused.path("auditRecorded").path("refused").asText(), refused.toString()),
            () -> org.junit.jupiter.api.Assertions.assertEquals(true, written.path("auditRecorded").path("ok").asBoolean(false), written.toString()),
            () -> assertFalse(none.has("auditRecorded"), none.toString()));
    }

    @Test
    @DisplayName("F3-1 (C1.1-3): a refused audit write is printed to the lead in the pushed report as one line; a written audit or no audit prints no such line")
    void aRefusedAuditWriteIsPrintedToTheLead() throws Exception {
        String refusedLine = "Audit not recorded: no project record is known for this chat";
        JsonNode refusedAnswer = JSON.readTree(
            "{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"auditRecorded\":{\"ok\":false,\"refused\":\"no project record is known for this chat\"}}");
        JsonNode writtenAnswer = JSON.readTree(
            "{\"cleanExit\":true,\"answer\":\"REPORT: done\",\"auditRecorded\":{\"ok\":true,\"refused\":\"\"}}");
        JsonNode noneAnswer = JSON.readTree("{\"cleanExit\":true,\"answer\":\"REPORT: done\"}");

        String refused = HireReport.ofAll(List.of(eventOf(refusedAnswer)), List.of());
        String written = HireReport.ofAll(List.of(eventOf(writtenAnswer)), List.of());
        String none = HireReport.ofAll(List.of(eventOf(noneAnswer)), List.of());

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals(1, refused.lines().filter(line -> line.equals(refusedLine)).count(), refused),
            () -> assertFalse(written.lines().anyMatch(line -> line.startsWith("Audit not recorded")), written),
            () -> assertFalse(none.lines().anyMatch(line -> line.startsWith("Audit not recorded")), none));
    }

    private static HireRegistry.Event eventOf(JsonNode answer) {
        return new HireRegistry.Event("finished", "plan-1", "Dora", "developer", "brief", "plan-ce", answer);
    }

    /** The report's text line that starts with this label, or the empty string when it has none. */
    private static String lineOf(String report, String label) {
        return report.lines().filter(line -> line.startsWith(label)).findFirst().orElse("");
    }

    private static final String NOT_PROVEN_ANSWER = "{\"cleanExit\":true,\"answer\":\"REPORT: text\",\"stepsPassed\":1,\"stepsDeclared\":2,\"changedFileCount\":2}";
    private static final String NOTHING_DONE_ANSWER = "{\"cleanExit\":true,\"answer\":\"REPORT: text\",\"stepsPassed\":0,\"stepsDeclared\":1,\"changedFileCount\":0}";
    private static final String LIMIT_KEPT_ANSWER = "{\"cleanExit\":false,\"answer\":\"REPORT: text\",\"stoppedBy\":\"cost limit\",\"cutAt\":4,\"changedFileCount\":3}";
    private static final String LIMIT_NOTHING_ANSWER = "{\"cleanExit\":false,\"answer\":\"REPORT: text\",\"stoppedBy\":\"cost limit\",\"cutAt\":4,\"changedFileCount\":0}";

    @Test
    @DisplayName("FX-E5 (b9): a hire with failed checks that changed 2 files says 'State: not proven, work kept', carries outcome NOT_PROVEN, and keeps its state word failed in the data")
    void aHireWithFailedChecksAndWorkKeptSaysItsOutcomeAndKeepsItsStateWord() throws Exception {
        String report = reportOf(NOT_PROVEN_ANSWER);
        JsonNode told = HireReport.shortOf(JSON.readTree(NOT_PROVEN_ANSWER));

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals("State: not proven, work kept", lineOf(report, "State: "), report),
            () -> org.junit.jupiter.api.Assertions.assertEquals("NOT_PROVEN", told.path("outcome").path("kind").asText(), told.toString()),
            () -> org.junit.jupiter.api.Assertions.assertEquals("not proven, work kept", told.path("outcome").path("words").asText(), told.toString()),
            () -> org.junit.jupiter.api.Assertions.assertEquals("not proven", told.path("outcome").path("counted").asText(), told.toString()),
            () -> org.junit.jupiter.api.Assertions.assertEquals("failed", told.path("state").asText(), "the state word of the data stays as it was"));
    }

    @Test
    @DisplayName("FX-E5 (b10): a hire that failed and changed no file says 'State: nothing done'; one cut at its limit with no file changed says 'ended at its limit, nothing changed'")
    void aHireThatLeftNothingSaysSo() throws Exception {
        String nothing = reportOf(NOTHING_DONE_ANSWER);
        String cutWithNothing = reportOf(LIMIT_NOTHING_ANSWER);

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals("State: nothing done", lineOf(nothing, "State: "), nothing),
            () -> org.junit.jupiter.api.Assertions.assertEquals("NOTHING_DONE", HireReport.shortOf(JSON.readTree(NOTHING_DONE_ANSWER)).path("outcome").path("kind").asText()),
            () -> org.junit.jupiter.api.Assertions.assertEquals("State: ended at its limit, nothing changed", lineOf(cutWithNothing, "State: "), cutWithNothing),
            () -> org.junit.jupiter.api.Assertions.assertEquals("LIMIT_NOTHING", HireReport.shortOf(JSON.readTree(LIMIT_NOTHING_ANSWER)).path("outcome").path("kind").asText()));
    }

    @Test
    @DisplayName("FX-E5 (b11): a hire cut at its limit with files changed says 'State: ended at its limit, work kept'")
    void aHireCutAtItsLimitWithWorkKeptSaysSo() throws Exception {
        String report = reportOf(LIMIT_KEPT_ANSWER);

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals("State: ended at its limit, work kept", lineOf(report, "State: "), report),
            () -> org.junit.jupiter.api.Assertions.assertEquals("LIMIT_KEPT", HireReport.shortOf(JSON.readTree(LIMIT_KEPT_ANSWER)).path("outcome").path("kind").asText()));
    }

    @Test
    @DisplayName("FX-E5 (b12): a clean hire says 'State: done' and carries outcome DONE")
    void aCleanHireSaysDoneAndCarriesTheOutcomeDone() throws Exception {
        String answer = "{\"cleanExit\":true,\"answer\":\"REPORT: text\",\"stepsPassed\":2,\"stepsDeclared\":2,\"changedFileCount\":1}";
        String report = reportOf(answer);
        JsonNode told = HireReport.shortOf(JSON.readTree(answer));

        assertAll(
            () -> org.junit.jupiter.api.Assertions.assertEquals("State: done", lineOf(report, "State: "), report),
            () -> org.junit.jupiter.api.Assertions.assertEquals("DONE", told.path("outcome").path("kind").asText(), told.toString()),
            () -> org.junit.jupiter.api.Assertions.assertEquals("done", told.path("state").asText()));
    }

    @Test
    @DisplayName("FX-E5 (b13): no text line of the report of a hire that left something, or nothing, or was done says 'failed', except an 'Ended because' line that quotes a reason")
    void noTextLineOfAnEndedHiresReportSaysFailed() throws Exception {
        List<String> answers = List.of(NOT_PROVEN_ANSWER, NOTHING_DONE_ANSWER, LIMIT_KEPT_ANSWER, LIMIT_NOTHING_ANSWER,
            "{\"cleanExit\":true,\"answer\":\"REPORT: text\",\"stepsPassed\":2,\"stepsDeclared\":2,\"changedFileCount\":1}");
        List<org.junit.jupiter.api.function.Executable> checks = new java.util.ArrayList<>();
        for (String answer : answers) {
            String report = reportOf(answer);
            for (String line : report.lines().toList()) {
                if (!line.startsWith("Ended because")) {
                    checks.add(() -> assertFalse(line.contains("failed"), "a report line says failed: " + line + " in " + report));
                }
            }
        }
        assertAll(checks);
    }
}
