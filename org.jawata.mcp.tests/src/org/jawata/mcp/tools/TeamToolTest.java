package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.execution.EndedWork;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Phase 2b_1 item 6: the {@code team} tool holds the two things a lead says to the hires under it, {@code ask} and {@code widen}, which were
 * actions of the hire tool. The shape is read here the way {@code tools/list} reads it, from the registry's definition of the tool.
 */
class TeamToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("item 6, 28hb-234: the team tool is published with the actions ask, widen and narrow, and action is required")
    @SuppressWarnings("unchecked")
    void theTeamToolIsPublishedWithAskWidenNarrowAndInstruct() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new TeamTool());
        Map<String, Object> definition = registry.getToolDefinitions().stream()
            .filter(published -> "team".equals(published.get("name"))).findFirst().orElseThrow();
        Map<String, Object> schema = (Map<String, Object>) definition.get("inputSchema");
        Map<String, Object> action = (Map<String, Object>) ((Map<String, Object>) schema.get("properties")).get("action");

        assertAll(
            () -> assertEquals(Set.of("ask", "widen", "narrow", "instruct", "handover"), new HashSet<>((Collection<?>) action.get("enum")), "the actions: " + action),
            () -> assertTrue(((Collection<?>) schema.get("required")).contains("action"), "required: " + schema.get("required")));
    }

    @Test
    @DisplayName("item 6, moved from the hire tool: an ask without a question is refused naming question")
    void askWithoutAQuestionIsRefusedNamingQuestion() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "ask"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "an ask without a question was answered"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("question"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("item 6, moved from the hire tool: a widen without a hireId is refused naming hireId")
    void widenWithoutAHireIdIsRefusedNamingHireId() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "widen"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a widen without a hireId was answered"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("hireId"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("item 6: an action that is neither ask nor widen is refused naming action")
    void anyOtherActionIsRefusedNamingAction() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "hire"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "an action of the hire tool was answered by the team tool"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("action"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("28hb-234 (6): team(action=narrow) called by the lead narrows the hire's claims to the paths given and answers like widen: the hireId and the claims now held")
    @SuppressWarnings("unchecked")
    void narrowCalledByTheLeadShrinksTheHiresClaimsAndAnswersLikeWiden() throws Exception {
        String fileA = java.nio.file.Paths.get(System.getProperty("java.io.tmpdir"), "f1t", "src", "A.java")
            .toAbsolutePath().normalize().toString().replace('\\', '/');
        String fileB = java.nio.file.Paths.get(System.getProperty("java.io.tmpdir"), "f1t", "src", "B.java")
            .toAbsolutePath().normalize().toString().replace('\\', '/');
        java.util.concurrent.CountDownLatch registered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (org.jawata.mcp.execution.HireRegistry.Registration hire = org.jawata.mcp.execution.HireRegistry.shared()
                .begin("developer", "f1t narrow", "", "f1t-lead", java.util.Optional.empty())) {
                org.jawata.mcp.execution.HireRegistry.shared().planOpened("f1t-hire");
                hire.claim(java.util.List.of(fileA, fileB));
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        ToolResponse narrowed;
        try {
            assertTrue(registered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the hire did not register");
            narrowed = org.jawata.mcp.models.CallerIdentity.supplied("f1t-lead").speaking(() -> new TeamTool().execute(
                JSON.createObjectNode().put("action", "narrow").put("hireId", "f1t-hire").set("claims", JSON.createArrayNode().add(fileA))));
        } finally {
            end.countDown();
            thread.join(5_000);
        }

        Map<String, Object> data = narrowed.isSuccess() ? (Map<String, Object>) narrowed.getData() : Map.of();
        assertAll(
            () -> assertTrue(narrowed.isSuccess(), "the narrow was refused: " + narrowed.getError()),
            () -> assertEquals("f1t-hire", data.get("hireId"), "the answer: " + data),
            () -> assertEquals(Set.of(fileA),new HashSet<>((Collection<?>) data.get("claims")), "the claims now held: " + data));
    }

    @Test
    @DisplayName("28hb-234 (7): a narrow without a hireId is refused naming hireId, and without claims naming claims")
    void narrowWithoutAHireIdOrWithoutClaimsIsRefusedNamingWhatIsMissing() {
        ToolResponse noHire = new TeamTool().execute(JSON.createObjectNode().put("action", "narrow"));
        ToolResponse noClaims = new TeamTool().execute(JSON.createObjectNode().put("action", "narrow").put("hireId", "f1t-hire"));

        assertAll(
            () -> assertFalse(noHire.isSuccess(), "a narrow without a hireId was answered"),
            () -> assertTrue(String.valueOf(noHire.getError()).contains("hireId"), String.valueOf(noHire.getError())),
            () -> assertFalse(noClaims.isSuccess(), "a narrow without claims was answered"),
            () -> assertTrue(String.valueOf(noClaims.getError()).contains("claims"), String.valueOf(noClaims.getError())));
    }

    @Test
    @DisplayName("28hb-234 (8): the refusal of an unknown action names narrow among the actions")
    void theRefusalOfAnUnknownActionNamesNarrow() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "hire"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "an action of the hire tool was answered by the team tool"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("narrow"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("28hb-234 F2 (6): team(action=instruct) called as the lead's hirer answers the hireId and delivered true, and the lead's inbox holds the instruction as a working turn")
    @SuppressWarnings("unchecked")
    void instructCalledByTheLeadsHirerDeliversTheInstructionToTheLeadsInbox() throws Exception {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        ToolResponse instructed;
        boolean held;
        String prompt;
        try (org.jawata.mcp.execution.HireRegistry.Registration lead = hires.begin("pm", "f2b instruct", "", "f2b-main", java.util.Optional.empty())) {
            hires.planOpened("f2b-lead");
            try (org.jawata.mcp.execution.HireRegistry.Inbox inbox = hires.inboxFor("f2b-lead")) {
                instructed = org.jawata.mcp.models.CallerIdentity.supplied("f2b-main").speaking(() -> new TeamTool().execute(
                    JSON.createObjectNode().put("action", "instruct").put("hireId", "f2b-lead").put("text", "write the failing test first")));
                held = inbox.hasQuestion();
                prompt = inbox.takeQuestion().map(org.jawata.mcp.execution.HireRegistry.Question::prompt).orElse("");
            }
        }

        Map<String, Object> data = instructed.isSuccess() ? (Map<String, Object>) instructed.getData() : Map.of();
        String given = prompt;
        assertAll(
            () -> assertTrue(instructed.isSuccess(), "the instruction was refused: " + instructed.getError()),
            () -> assertEquals("f2b-lead", data.get("hireId"), "the answer: " + data),
            () -> assertEquals(Boolean.TRUE, data.get("delivered"), "the answer: " + data),
            () -> assertTrue(held, "the lead's inbox holds no instruction"),
            () -> assertTrue(given.startsWith("INSTRUCTION.") && given.contains("write the failing test first") && !given.contains("ANSWER ONLY"),
                "the lead was not given a working turn with the text: " + given));
    }

    @Test
    @DisplayName("28hb-234 F2 (7): an instruct without a hireId is refused naming hireId, and without text naming text")
    void instructWithoutAHireIdOrWithoutTextIsRefusedNamingWhatIsMissing() {
        ToolResponse noHire = new TeamTool().execute(JSON.createObjectNode().put("action", "instruct").put("text", "do it"));
        ToolResponse noText = new TeamTool().execute(JSON.createObjectNode().put("action", "instruct").put("hireId", "f2b-lead"));

        assertAll(
            () -> assertFalse(noHire.isSuccess(), "an instruct without a hireId was answered"),
            () -> assertTrue(String.valueOf(noHire.getError()).contains("hireId"), String.valueOf(noHire.getError())),
            () -> assertFalse(noText.isSuccess(), "an instruct without text was answered"),
            () -> assertTrue(String.valueOf(noText.getError()).contains("text"), String.valueOf(noText.getError())));
    }

    @Test
    @DisplayName("28hb-234 F2 (8): the refusal of an unknown action names instruct among the actions")
    void theRefusalOfAnUnknownActionNamesInstruct() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "hire"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "an action of the hire tool was answered by the team tool"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("instruct"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("28hb-234 F2 (9): an instruct by a caller that is not above the lead answers INSTRUCTION_REFUSED with the registry's refusal text, and nothing reaches the inbox")
    void instructByACallerThatIsNotAboveTheLeadAnswersInstructionRefused() throws Exception {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        ToolResponse refused;
        boolean held;
        try (org.jawata.mcp.execution.HireRegistry.Registration lead = hires.begin("pm", "f2b stranger", "", "f2b-main-9", java.util.Optional.empty())) {
            hires.planOpened("f2b-lead-9");
            try (org.jawata.mcp.execution.HireRegistry.Inbox inbox = hires.inboxFor("f2b-lead-9")) {
                refused = org.jawata.mcp.models.CallerIdentity.supplied("f2b-stranger-9").speaking(() -> new TeamTool().execute(
                    JSON.createObjectNode().put("action", "instruct").put("hireId", "f2b-lead-9").put("text", "do it")));
                held = inbox.hasQuestion();
            }
        }

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a caller that is not above the lead gave it an instruction"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("INSTRUCTION_REFUSED"), String.valueOf(refused.getError())),
            () -> assertTrue(String.valueOf(refused.getError()).contains("only the lead of hire f2b-lead-9 (f2b-main-9)"), String.valueOf(refused.getError())),
            () -> assertFalse(held, "an instruction was delivered although it was refused"));
    }

    /** 28hb-236 (a): a hire of this seat under this key whose plan is open, held until {@code end}; the first name the registry gave it is read by {@code nameOf}. */
    private static void addressedHire(String key, String seat, String planId, java.util.concurrent.CountDownLatch end, java.util.List<Thread> started)
        throws InterruptedException {
        java.util.concurrent.CountDownLatch registered = new java.util.concurrent.CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (org.jawata.mcp.execution.HireRegistry.Registration hire = org.jawata.mcp.execution.HireRegistry.shared()
                .begin(seat, "a236 " + planId, "", key, java.util.Optional.empty())) {
                org.jawata.mcp.execution.HireRegistry.shared().planOpened(planId);
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        started.add(thread);
        assertTrue(registered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the hire did not register");
    }

    /** What each hire of the team is asked, by plan id: asks the team of this key once and takes each hire's question from its inbox. */
    private static Map<String, String> askedOf(String key, String question, String... planIds) {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        Map<String, String> asked = new java.util.LinkedHashMap<>();
        java.util.List<org.jawata.mcp.execution.HireRegistry.Inbox> inboxes = new java.util.ArrayList<>();
        try {
            for (String planId : planIds) {
                inboxes.add(hires.inboxFor(planId));
            }
            TeamTool.askTheTeam(JSON.createObjectNode().put("action", "ask").put("question", question),
                java.util.Optional.of(org.jawata.mcp.models.CallerIdentity.supplied(key)));
            for (int i = 0; i < planIds.length; i++) {
                asked.put(planIds[i], inboxes.get(i).takeQuestion().map(org.jawata.mcp.execution.HireRegistry.Question::prompt).orElse("(nothing asked)"));
            }
        } finally {
            inboxes.forEach(org.jawata.mcp.execution.HireRegistry.Inbox::close);
        }
        return asked;
    }

    @Test
    @DisplayName("28hb-236 (a) (1): a team ask of \"go on\" reaches a named chief engineer as \"To <its name> (chief-engineer): go on\"")
    void aTeamAskReachesAHireAddressedByNameAndSeat() throws Exception {
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Thread> started = new java.util.ArrayList<>();
        String name;
        String prompt;
        try {
            addressedHire("a236a-key", "chief-engineer", "plan-a236a-ce", end, started);
            name = org.jawata.mcp.execution.HireRegistry.shared().nameOf("chief-engineer", "a236 plan-a236a-ce").orElseThrow();
            prompt = askedOf("a236a-key", "go on", "plan-a236a-ce").get("plan-a236a-ce");
        } finally {
            end.countDown();
            for (Thread thread : started) {
                thread.join(5_000);
            }
        }

        assertTrue(prompt.contains("To " + name + " (chief-engineer): go on"), "the hire was asked: " + prompt);
    }

    @Test
    @DisplayName("28hb-236 (a) (2): two hires asked at once each receive their own addressee line")
    void twoHiresAskedAtOnceEachReceiveTheirOwnAddressee() throws Exception {
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Thread> started = new java.util.ArrayList<>();
        String firstName;
        String secondName;
        Map<String, String> asked;
        try {
            addressedHire("a236b-key", "chief-engineer", "plan-a236b-ce", end, started);
            addressedHire("a236b-key", "pm", "plan-a236b-pm", end, started);
            firstName = org.jawata.mcp.execution.HireRegistry.shared().nameOf("chief-engineer", "a236 plan-a236b-ce").orElseThrow();
            secondName = org.jawata.mcp.execution.HireRegistry.shared().nameOf("pm", "a236 plan-a236b-pm").orElseThrow();
            asked = askedOf("a236b-key", "go on", "plan-a236b-ce", "plan-a236b-pm");
        } finally {
            end.countDown();
            for (Thread thread : started) {
                thread.join(5_000);
            }
        }

        assertAll(
            () -> assertTrue(asked.get("plan-a236b-ce").contains("To " + firstName + " (chief-engineer): go on"), "the chief engineer was asked: " + asked),
            () -> assertTrue(asked.get("plan-a236b-pm").contains("To " + secondName + " (pm): go on"), "the pm was asked: " + asked),
            () -> assertFalse(asked.get("plan-a236b-ce").contains("(pm)"), "the chief engineer was addressed as the pm: " + asked));
    }

    @Test
    @DisplayName("28hb-236 (a) (3): a hire that carries no name is addressed as \"To (<seat>): go on\"")
    void aHireWithNoNameIsAddressedBySeatAlone() throws Exception {
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Thread> started = new java.util.ArrayList<>();
        boolean named;
        String prompt;
        try {
            addressedHire("a236c-key", "observer", "plan-a236c-ob", end, started);
            named = org.jawata.mcp.execution.HireRegistry.shared().nameOf("observer", "a236 plan-a236c-ob").isPresent();
            prompt = askedOf("a236c-key", "go on", "plan-a236c-ob").get("plan-a236c-ob");
        } finally {
            end.countDown();
            for (Thread thread : started) {
                thread.join(5_000);
            }
        }

        assertAll(
            () -> assertFalse(named, "CONTROL: the observer carries a name, so the case is not the hire with none"),
            () -> assertTrue(prompt.contains("To (observer): go on"), "the hire was asked: " + prompt));
    }

    /** 28hb-230: a hire running under this lead until {@code end}, its brain having reported this cost. */
    private static void runningUnder(String leadId, String planId, double cost, java.util.concurrent.CountDownLatch end, java.util.List<Thread> started)
        throws InterruptedException {
        java.util.concurrent.CountDownLatch registered = new java.util.concurrent.CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (org.jawata.mcp.execution.HireRegistry.Registration hire = org.jawata.mcp.execution.HireRegistry.shared()
                .begin("developer", "r230 " + planId, "", leadId, java.util.Optional.empty())) {
                org.jawata.mcp.execution.HireRegistry.shared().planOpened(planId);
                org.jawata.mcp.execution.HireRegistry.shared().noteUsage(java.util.OptionalLong.of(1000), java.util.OptionalDouble.of(cost));
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        started.add(thread);
        assertTrue(registered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the hire did not register");
    }

    /** 28hb-231: a hire under this lead that opened a call and then is {@code waiting} (its turn ended), has the call {@code running}, or had it {@code ended}. */
    private static void inACall(String leadId, String planId, String how, java.util.concurrent.CountDownLatch end, java.util.List<Thread> started)
        throws InterruptedException {
        java.util.concurrent.CountDownLatch registered = new java.util.concurrent.CountDownLatch(1);
        Thread thread = new Thread(() -> {
            org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
            try (org.jawata.mcp.execution.HireRegistry.Registration hire = hires.begin("developer", "r231 " + planId, "", leadId, java.util.Optional.empty())) {
                hires.planOpened(planId);
                hires.noteToolCall("call-" + planId, "mcp__jawata__git", JSON.createObjectNode());
                if ("waiting".equals(how)) {
                    hires.nowWaiting();
                } else if ("ended".equals(how)) {
                    hires.noteToolCallEnd("call-" + planId);
                }
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        started.add(thread);
        assertTrue(registered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the hire did not register");
    }

    @Test
    @DisplayName("28hb-231 (1, 2, 3, 5): the team answer shows a current call and its seconds only for the hire whose call runs, none for a waiting hire or a hire whose call ended, and every row keeps its state and its figures")
    @SuppressWarnings("unchecked")
    void theTeamAnswerShowsACurrentCallOnlyWhileOneRuns() throws Exception {
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Thread> started = new java.util.ArrayList<>();
        ToolResponse answered;
        try {
            inACall("r231e-key", "plan-r231e-waits", "waiting", end, started);
            inACall("r231e-key", "plan-r231e-runs", "running", end, started);
            inACall("r231e-key", "plan-r231e-ended", "ended", end, started);
            answered = TeamTool.askTheTeam(JSON.createObjectNode().put("action", "ask").put("question", "what are you doing?"),
                java.util.Optional.of(org.jawata.mcp.models.CallerIdentity.supplied("r231e-key")));
        } finally {
            end.countDown();
            for (Thread thread : started) {
                thread.join(5_000);
            }
        }

        java.util.List<Map<String, Object>> team = (java.util.List<Map<String, Object>>) ((Map<String, Object>) answered.getData()).get("team");
        Map<String, Map<String, Object>> facts = new java.util.HashMap<>();
        Map<String, Map<String, Object>> rows = new java.util.HashMap<>();
        for (Map<String, Object> row : team) {
            rows.put(String.valueOf(row.get("planId")), row);
            facts.put(String.valueOf(row.get("planId")), (Map<String, Object>) row.getOrDefault("facts", Map.of()));
        }
        assertAll(
            () -> assertEquals(3, team.size(), "the three hires are listed: " + team),
            () -> assertEquals("waiting", facts.get("plan-r231e-waits").get("state"), "the state of the waiting hire: " + facts),
            () -> assertTrue(!facts.get("plan-r231e-waits").containsKey("currentCall") && !facts.get("plan-r231e-waits").containsKey("currentCallSeconds"),
                "THE CLAIM: the waiting hire shows its last call: " + facts),
            () -> assertEquals("working", facts.get("plan-r231e-runs").get("state"), "the state of the hire whose call runs: " + facts),
            () -> assertEquals("mcp__jawata__git", facts.get("plan-r231e-runs").get("currentCall"), "the running call is not shown: " + facts),
            () -> assertTrue(facts.get("plan-r231e-runs").get("currentCallSeconds") instanceof Number, "the running call came without its seconds: " + facts),
            () -> assertEquals("working", facts.get("plan-r231e-ended").get("state"), "the state of the hire whose call ended: " + facts),
            () -> assertTrue(!facts.get("plan-r231e-ended").containsKey("currentCall") && !facts.get("plan-r231e-ended").containsKey("currentCallSeconds"),
                "THE CLAIM: the hire whose call ended shows it: " + facts),
            () -> assertTrue(rows.values().stream().allMatch(row -> row.get("soFar") instanceof Map<?, ?> soFar && soFar.containsKey("toolSteps") && soFar.containsKey("costUsd")),
                "a row lost its figures: " + rows));
    }

    @Test
    @DisplayName("28hb-230 (5): the team answer shows, for a lead, the figure the registry rolls up for it: its hire below it and what ended under that hire, not a second computation")
    @SuppressWarnings("unchecked")
    void theTeamAnswerShowsTheRegistrysFigureBelowALead() throws Exception {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        java.util.List<Thread> started = new java.util.ArrayList<>();
        ToolResponse answered;
        java.util.Optional<org.jawata.mcp.execution.HireTotals> registry;
        try {
            runningUnder("r230e-key", "plan-r230e-lead", 1.0, end, started);
            runningUnder("plan-r230e-lead", "plan-r230e-h", 5.0, end, started);
            Thread ended = new Thread(() -> {
                try (org.jawata.mcp.execution.HireRegistry.Registration hire = hires.begin("developer", "r230 plan-r230e-h1", "", "plan-r230e-h", java.util.Optional.empty())) {
                    hires.planOpened("plan-r230e-h1");
                }
                hires.record("developer", "r230 plan-r230e-h1", JSON.createObjectNode().put("plan", "plan-r230e-h1").put("name", "r230").put("costUsd", 2.0));
            });
            ended.start();
            ended.join(5_000);
            registry = hires.rolledUpUnder("plan-r230e-lead");
            answered = TeamTool.askTheTeam(JSON.createObjectNode().put("action", "ask").put("question", "what are you doing?"),
                java.util.Optional.of(org.jawata.mcp.models.CallerIdentity.supplied("r230e-key")));
        } finally {
            end.countDown();
            for (Thread thread : started) {
                thread.join(5_000);
            }
        }

        Map<String, Object> data = (Map<String, Object>) answered.getData();
        Map<String, Object> leadRow = ((java.util.List<Map<String, Object>>) data.get("team")).stream()
            .filter(row -> "plan-r230e-lead".equals(row.get("planId"))).findFirst().orElse(Map.of());
        Map<String, Object> below = (Map<String, Object>) ((Map<String, Object>) leadRow.getOrDefault("soFar", Map.of())).getOrDefault("below", Map.of());
        assertAll(
            () -> assertTrue(registry.isPresent(), "the registry rolls up nothing for the lead"),
            () -> assertEquals(2, registry.map(org.jawata.mcp.execution.HireTotals::hires).orElse(0), "the registry's hires below the lead: " + registry),
            () -> assertEquals(registry.map(org.jawata.mcp.execution.HireTotals::hires).orElse(-1), below.get("hires"), "the answer's hires below: " + leadRow),
            () -> assertEquals(7.0, ((Number) below.getOrDefault("costUsd", -1.0)).doubleValue(), 1e-9, "the answer's cost below: " + leadRow),
            () -> assertEquals(registry.map(org.jawata.mcp.execution.HireTotals::costUsd).orElse(-1.0), ((Number) below.getOrDefault("costUsd", -2.0)).doubleValue(), 1e-9,
                "the answer's cost is not the registry's: " + leadRow));
    }

    @Test
    @DisplayName("28h-bugfixes 2e W10 (D13 item 6): an instruction for a worker whose run has ended, given by its lead, starts a run through the hire "
        + "tool that continues that worker (the hire tool is called as the lead, with continues and the text as the brief); a caller that is not "
        + "above the lead, a worker of which nothing is kept, and a team tool that can start nothing are refused, the refusal naming a hire with fixes")
    @SuppressWarnings("unchecked")
    void anInstructionForAnEndedWorkerContinuesItThroughTheHireTool() throws Exception {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        String worker = "w10-worker-" + System.nanoTime();
        String lead = "w10-lead-" + System.nanoTime();
        hires.keepForACorrection(worker, new org.jawata.mcp.execution.EndedWork(
            JSON.createObjectNode().put("seat", "developer").put("brief", "the first brief"), "brain-session-1", "Tim", "developer", lead, "", 0L, true, false, 0L));
        java.util.List<String> hireCalls = new java.util.concurrent.CopyOnWriteArrayList<>();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "hire";
            }

            @Override
            public String getDescription() {
                return "stands in for the hire tool: it keeps who called it and with what, and answers as a hire that started";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(com.fasterxml.jackson.databind.JsonNode arguments) {
                hireCalls.add(org.jawata.mcp.models.CallerIdentity.serving().map(org.jawata.mcp.models.CallerIdentity::id).orElse("nobody") + " " + arguments);
                return ToolResponse.success(Map.of("hireId", "plan-of-the-correction", "state", "running"));
            }
        });
        TeamTool team = new TeamTool(() -> registry);
        com.fasterxml.jackson.databind.node.ObjectNode correction = JSON.createObjectNode().put("action", "instruct").put("hireId", worker)
            .put("text", "the null check is missing in parse");

        ToolResponse byAnother = org.jawata.mcp.models.CallerIdentity.supplied("w10-somebody-else").speaking(() -> team.execute(correction));
        int startedForAnother = hireCalls.size();
        ToolResponse byTheLead = org.jawata.mcp.models.CallerIdentity.supplied(lead).speaking(() -> team.execute(correction));
        ToolResponse nothingKept = org.jawata.mcp.models.CallerIdentity.supplied(lead).speaking(() -> team.execute(
            JSON.createObjectNode().put("action", "instruct").put("hireId", "w10-never-hired").put("text", "do it again")));
        ToolResponse startsNothing = org.jawata.mcp.models.CallerIdentity.supplied(lead).speaking(() -> new TeamTool().execute(correction));

        Map<String, Object> data = byTheLead.isSuccess() ? (Map<String, Object>) byTheLead.getData() : Map.of();
        assertAll(
            () -> assertTrue(byTheLead.isSuccess(), "THE CLAIM: the lead's correction for its ended worker was refused: " + byTheLead.getError()),
            () -> assertEquals("plan-of-the-correction", data.get("hireId"), "the answer does not name the hire that was started: " + data),
            () -> assertEquals(worker, data.get("continues"), "the answer does not name the hire it continues: " + data),
            () -> assertEquals(1, hireCalls.size(), "the hire tool was not called once: " + hireCalls),
            () -> assertTrue(hireCalls.stream().anyMatch(call -> call.startsWith(lead + " ") && call.contains("\"continues\":\"" + worker + "\"")
                && call.contains("\"brief\":\"the null check is missing in parse\"")), "the hire tool was not called as the lead with continues and the text: " + hireCalls),
            () -> assertFalse(byAnother.isSuccess(), "a caller that is not above the worker's lead corrected its work"),
            () -> assertEquals(0, startedForAnother, "a hire was started for a caller that is not above the worker's lead: " + hireCalls),
            () -> assertFalse(nothingKept.isSuccess(), "a hire of which nothing is kept was continued"),
            () -> assertEquals("INSTRUCTION_REFUSED", nothingKept.getError().getCode()),
            () -> assertTrue((nothingKept.getError().getMessage() + " " + nothingKept.getError().getHint()).contains("fixes"),
                "the refusal does not name the other way, a hire with fixes: " + nothingKept.getError()),
            () -> assertFalse(startsNothing.isSuccess(), "a team tool that can start nothing answered that it continued the worker"));
    }
}
