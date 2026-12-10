package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-216 (piece CAP): records the engine's own card sequence and team-list answers for a pm, its chief engineer and a developer, so the
 * Agent Control panel can be tested against real engine output. The stand-ins are threads that make the registry calls the engine makes for
 * them, in the engine's order; the principal's hire call is an echo streamed by the stand-in brain. Written without helper methods, by the
 * duplicate gate's instruction. By default the captured sequence is compared with the tracked chat-view fixture (located by the property
 * jawata.capture.fixture, else ../jawata-chat relative to the checkout root) and the test is skipped when that fixture is absent; the fixture
 * is written only when the property jawata.capture.regenerate is true. Within one scenario the captured names are aliases of the fixture's names,
 * one to one; the alias maps are cleared at each scenario, because each scenario draws its own names.
 */
class EngineCardSequenceCaptureTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String[] FIELDS = {"planId", "parentPlanId", "enginePlan", "seat", "name", "task", "state"};

    @Test
    @DisplayName("28hb-216: the engine's card sequence and team answers for a pm, its chief engineer and a developer are recorded, NEW and CONTINUED")
    void recordsTheEngineCardSequence() throws Exception {
        final ObjectMapper json = JSON;
        final List<Map<String, Object>> lines = new ArrayList<>();
        for (String scenario : new String[] {"new", "continued"}) {
            final boolean continued = scenario.equals("continued");
            final List<JsonNode> said = new ArrayList<>();
            final String principalKey = scenario + "-principal";
            final String pmKey = scenario + "-pm-key";
            final String ceKey = scenario + "-ce-key";
            final String planPm = scenario + "-plan-pm";
            final String planCe = scenario + "-plan-ce";
            final String planDev = scenario + "-plan-dev";
            final List<String[]> specs = new ArrayList<>();
            final List<CountDownLatch> stops = new ArrayList<>();
            final List<Thread> threads = new ArrayList<>();
            final Set<Integer> open = new TreeSet<>();

            AgentBrain brain = new AgentBrain() {
                @Override
                public void answer(String prompt, Consumer<String> chunks) {
                    answer(prompt, chunks, call -> { });
                }

                @Override
                public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
                    String callId = scenario + "-call-pm";
                    ObjectNode call = json.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", callId)
                        .put("status", "pending").put("title", "mcp__jawata-javata-dev__hire");
                    call.putObject("rawInput").put("hirer", "main").put("seat", "pm").put("brief", scenario + " run the sprint");
                    toolCalls.accept(call);
                    toolCalls.accept(json.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", callId)
                        .put("status", "completed").put("title", "mcp__jawata-javata-dev__hire")
                        .put("rawOutput", "{\"data\":{\"hireId\":\"" + planPm + "\",\"name\":\"pm-stand-in\"}}"));
                    chunks.accept("ok");
                }

                @Override
                public Optional<String> toolSessionKey() {
                    return Optional.of(principalKey);
                }
            };
            AcpServer server = new AcpServer(brain, List::of, message -> said.add(json.valueToTree(message)), TurnBoundary.open(),
                AgentRecorder.off(), null);
            server.receive(JsonRpcMessage.request(1, "session/new", json.createObjectNode().put("cwd", "/w")));
            final String session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow()
                .path("result").path("sessionId").asText();
            ObjectNode promptParams = json.createObjectNode().put("sessionId", session);
            promptParams.putArray("prompt").addObject().put("type", "text").put("text", "go");
            server.receive(JsonRpcMessage.request(2, "session/prompt", promptParams));

            final Function<String, String> nameOf = planId -> {
                for (JsonNode message : said) {
                    JsonNode meta = message.path("params").path("update").path("_meta").path("jawata/hire");
                    if (planId.equals(meta.path("planId").asText()) && !meta.path("name").asText("").isBlank()) {
                        return meta.path("name").asText();
                    }
                }
                return "";
            };
            final int[] ids = {10};
            final Runnable teamQuery = () -> server.receive(JsonRpcMessage.request(ids[0]++, "_jawata/hire/team",
                json.createObjectNode().put("sessionId", session)));
            final Runnable step = () -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                teamQuery.run();
            };
            final Function<String[], Integer> startHire = spec -> {
                CountDownLatch stop = new CountDownLatch(1);
                CountDownLatch registered = new CountDownLatch(1);
                Optional<String> continuing = spec[4] == null ? Optional.empty() : Optional.of(spec[4]);
                Thread thread = new Thread(() -> {
                    try (HireRegistry.Registration ignored = HireRegistry.shared().begin(spec[0], spec[1], "", spec[2], continuing)) {
                        HireRegistry.shared().planOpened(spec[3]);
                        registered.countDown();
                        stop.await();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
                thread.setDaemon(true);
                thread.start();
                try {
                    if (!registered.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("the hire did not register as running: " + spec[3]);
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                specs.add(spec);
                stops.add(stop);
                threads.add(thread);
                open.add(specs.size() - 1);
                return specs.size() - 1;
            };
            final Consumer<Integer> endHire = i -> {
                stops.get(i).countDown();
                try {
                    threads.get(i).join(5_000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                open.remove(i);
                String[] spec = specs.get(i);
                ObjectNode answer = json.createObjectNode().put("plan", spec[3]).put("name", nameOf.apply(spec[3]))
                    .put("cleanExit", true).put("answer", "");
                HireRegistry.shared().record(spec[0], spec[1], answer);
            };

            try {
                startHire.apply(new String[] {"pm", scenario + " run the sprint", principalKey, planPm, null});
                HireRegistry.shared().speaksFor(pmKey, planPm);
                step.run();
                int ce = startHire.apply(new String[] {"chief-engineer", scenario + " build the stage", pmKey, planCe, null});
                HireRegistry.shared().startedBy(planCe, planPm);
                HireRegistry.shared().speaksFor(ceKey, planCe);
                step.run();
                int dev = startHire.apply(new String[] {"developer", scenario + " write the test", ceKey, planDev, null});
                HireRegistry.shared().startedBy(planDev, planCe);
                step.run();
                if (continued) {
                    endHire.accept(dev);
                    endHire.accept(ce);
                    step.run();
                    String planCe2 = scenario + "-plan-ce-2";
                    String planDev2 = scenario + "-plan-dev-2";
                    String ceName = nameOf.apply(planCe);
                    startHire.apply(new String[] {"chief-engineer", scenario + " a second task for the stage", pmKey, planCe2,
                        ceName.isBlank() ? null : ceName});
                    HireRegistry.shared().startedBy(planCe2, planPm);
                    HireRegistry.shared().speaksFor(ceKey, planCe2);
                    step.run();
                    startHire.apply(new String[] {"developer", scenario + " write the second test", ceKey, planDev2, null});
                    HireRegistry.shared().startedBy(planDev2, planCe2);
                    step.run();
                }
                while (!open.isEmpty()) {
                    endHire.accept(open.iterator().next());
                }
                teamQuery.run();
            } finally {
                for (CountDownLatch stop : stops) {
                    stop.countDown();
                }
                for (Thread thread : threads) {
                    thread.join(5_000);
                }
                server.closed();
            }
            for (JsonNode message : said) {
                JsonNode update = message.path("params").path("update");
                JsonNode meta = update.path("_meta").path("jawata/hire");
                if (!meta.isMissingNode()) {
                    Map<String, Object> card = new LinkedHashMap<>();
                    card.put("scenario", scenario);
                    card.put("seq", 0);
                    card.put("kind", "card");
                    for (String field : FIELDS) {
                        JsonNode value = meta.get(field);
                        card.put(field, value == null || value.isNull() ? null : json.convertValue(value, Object.class));
                    }
                    card.put("toolCallId", update.hasNonNull("toolCallId") ? update.get("toolCallId").asText() : null);
                    card.put("sessionUpdate", update.hasNonNull("sessionUpdate") ? update.get("sessionUpdate").asText() : null);
                    lines.add(card);
                } else if (message.path("result").has("running")) {
                    for (String kind : new String[] {"team", "ended"}) {
                        JsonNode rows = message.path("result").path("team".equals(kind) ? "running" : "ended");
                        for (JsonNode row : rows) {
                            Map<String, Object> line = new LinkedHashMap<>();
                            line.put("scenario", scenario);
                            line.put("seq", 0);
                            line.put("kind", kind);
                            for (String field : FIELDS) {
                                JsonNode value = row.get(field);
                                line.put(field, value == null || value.isNull() ? null : json.convertValue(value, Object.class));
                            }
                            lines.add(line);
                        }
                    }
                }
            }
        }

        List<String> captured = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            lines.get(i).put("seq", i);
            String text = json.writeValueAsString(lines.get(i));
            captured.add(text);
            out.append(text).append('\n');
        }
        List<JsonNode> rows = new ArrayList<>();
        for (String text : captured) {
            rows.add(json.readTree(text));
        }
        boolean newPm = false;
        boolean newCe = false;
        boolean newDev = false;
        boolean newPmTeam = false;
        boolean newCeTeam = false;
        boolean newDevTeam = false;
        boolean contPm = false;
        boolean contDev = false;
        boolean contCeTeam = false;
        TreeSet<String> contCeNames = new TreeSet<>();
        int contCeCards = 0;
        for (JsonNode row : rows) {
            String scenario = row.path("scenario").asText();
            String kind = row.path("kind").asText();
            String seat = row.path("seat").asText();
            boolean card = "card".equals(kind);
            boolean team = "team".equals(kind);
            if ("new".equals(scenario)) {
                newPm |= card && "pm".equals(seat);
                newCe |= card && "chief-engineer".equals(seat);
                newDev |= card && "developer".equals(seat);
                newPmTeam |= team && "pm".equals(seat);
                newCeTeam |= team && "chief-engineer".equals(seat);
                newDevTeam |= team && "developer".equals(seat);
            }
            if ("continued".equals(scenario)) {
                contPm |= card && "pm".equals(seat);
                contDev |= card && "developer".equals(seat);
                contCeTeam |= team && "chief-engineer".equals(seat);
                if (card && "chief-engineer".equals(seat)) {
                    contCeCards++;
                    contCeNames.add(row.path("name").asText(""));
                }
            }
        }
        final boolean fNewPm = newPm;
        final boolean fNewCe = newCe;
        final boolean fNewDev = newDev;
        final boolean fNewPmTeam = newPmTeam;
        final boolean fNewCeTeam = newCeTeam;
        final boolean fNewDevTeam = newDevTeam;
        final boolean fContPm = contPm;
        final boolean fContDev = contDev;
        final boolean fContCeTeam = contCeTeam;
        final int fContCeCards = contCeCards;
        final TreeSet<String> fContCeNames = contCeNames;
        final List<JsonNode> fRows = rows;
        assertAll(
            () -> assertTrue(fNewPm, "NEW: no card line for the pm"),
            () -> assertTrue(fNewCe, "NEW: no card line for the chief engineer"),
            () -> assertTrue(fNewDev, "NEW: no card line for the developer"),
            () -> assertTrue(fNewPmTeam, "NEW: no team row for the pm"),
            () -> assertTrue(fNewCeTeam, "NEW: no team row for the chief engineer"),
            () -> assertTrue(fNewDevTeam, "NEW: no team row for the developer"),
            () -> assertTrue(fContPm, "CONTINUED: no card line for the pm"),
            () -> assertTrue(fContCeCards >= 2, "CONTINUED: fewer than two card lines for the chief engineer: " + fContCeCards),
            () -> assertTrue(fContCeNames.size() == 1 && !fContCeNames.first().isBlank(),
                "CONTINUED: the chief engineer's cards do not share one non-blank name: " + fContCeNames),
            () -> assertTrue(fContDev, "CONTINUED: no card line for the developer"),
            () -> assertTrue(fContCeTeam, "CONTINUED: no team row for the chief engineer"),
            () -> {
                for (int i = 0; i < fRows.size(); i++) {
                    JsonNode row = fRows.get(i);
                    assertTrue(row.path("seq").asInt(-1) == i, "seq is not 0..n-1 at line " + i);
                    for (String field : FIELDS) {
                        assertTrue(row.has(field), "line " + i + " lacks the field " + field);
                    }
                }
            });

        Path path;
        String override = System.getProperty("jawata.capture.fixture");
        if (override != null && !override.isBlank()) {
            path = Path.of(override);
        } else {
            Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            Path checkout = root;
            while (checkout != null && !Files.isDirectory(checkout.resolve("org.jawata.mcp.tests"))) {
                checkout = checkout.getParent();
            }
            path = (checkout == null ? root : checkout)
                .resolve("../jawata-chat/packages/chat-view/test/fixtures/engine-card-sequence.jsonl").normalize();
        }
        if ("true".equals(System.getProperty("jawata.capture.regenerate"))) {
            Files.createDirectories(path.getParent());
            Files.writeString(path, out.toString(), StandardCharsets.UTF_8);
        }
        assumeTrue(Files.isRegularFile(path), "fixture not found at " + path);
        List<String> expected = Files.readAllLines(path, StandardCharsets.UTF_8);
        int shared = Math.min(expected.size(), captured.size());
        String failure = "";
        Map<String, String> aliasFwd = new LinkedHashMap<>();
        Map<String, String> aliasBack = new LinkedHashMap<>();
        String previousScenario = null;
        for (int i = 0; i < shared && failure.isEmpty(); i++) {
            JsonNode wantLine = JSON.readTree(expected.get(i));
            String scenarioHere = wantLine.path("scenario").asText();
            if (!scenarioHere.equals(previousScenario)) {
                aliasFwd.clear();
                aliasBack.clear();
                previousScenario = scenarioHere;
            }
            JsonNode wantNode = wantLine.path("name");
            JsonNode gotNode = JSON.readTree(captured.get(i)).path("name");
            String wantName = wantNode.isTextual() ? wantNode.asText() : "";
            String gotName = gotNode.isTextual() ? gotNode.asText() : "";
            if (!wantName.isBlank() && !gotName.isBlank()) {
                String seenAs = aliasFwd.putIfAbsent(gotName, wantName);
                String seenBy = aliasBack.putIfAbsent(wantName, gotName);
                if (seenAs != null && !seenAs.equals(wantName)) {
                    failure = "captured name [" + gotName + "] meets two fixture names [" + seenAs + "] and [" + wantName
                        + "] at line " + (i + 1);
                } else if (seenBy != null && !seenBy.equals(gotName)) {
                    failure = "fixture name [" + wantName + "] meets two captured names [" + seenBy + "] and [" + gotName
                        + "] at line " + (i + 1);
                }
            }
            String aligned = captured.get(i);
            if (failure.isEmpty() && !aliasFwd.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(" + String.join("|",
                    aliasFwd.keySet().stream().map(java.util.regex.Pattern::quote).toList()) + ")\\b").matcher(aligned);
                while (m.find()) {
                    m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(aliasFwd.get(m.group(1))));
                }
                m.appendTail(sb);
                aligned = sb.toString();
            }
            if (failure.isEmpty() && !expected.get(i).equals(aligned)) {
                failure = "captured sequence differs from the fixture at line " + (i + 1)
                    + ": expected [" + expected.get(i) + "] actual [" + aligned + "]";
            }
        }
        if (failure.isEmpty() && expected.size() != captured.size()) {
            failure = "captured sequence has " + captured.size() + " lines, the fixture " + expected.size()
                + " (difference " + (captured.size() - expected.size()) + ")";
        }
        assertTrue(failure.isEmpty(), failure);
    }
}
