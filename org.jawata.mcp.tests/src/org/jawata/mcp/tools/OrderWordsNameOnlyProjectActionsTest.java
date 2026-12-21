package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The words an order hands the agent name tool actions of the {@code project} tool; each named action must be one the tool's published
 * schema offers, so that a word naming an action the tool does not have fails here rather than in the agent's hands.
 */
@SuppressWarnings("unchecked")
class OrderWordsNameOnlyProjectActionsTest {

    private static final Pattern ACTION = Pattern.compile("action ([a-z_]+)");
    private static final Instant GIVEN = Instant.parse("2026-12-10T10:00:00Z");

    private static List<Order> ordersOfTheThreeKinds() {
        return List.of(
            Order.waiting("o1", Order.Kind.IMPORT, "", How.VIEW, GIVEN),
            Order.waiting("o2", Order.Kind.STARTUP_DOCUMENT, "", How.VIEW, GIVEN),
            Order.waiting("o3", Order.Kind.PHASES, "28z", How.VIEW, GIVEN));
    }

    private static Set<String> namedActions(String text) {
        Set<String> named = new LinkedHashSet<>();
        Matcher matcher = ACTION.matcher(text);
        while (matcher.find()) {
            named.add(matcher.group(1));
        }
        return named;
    }

    private static Set<String> offeredActions() {
        Map<String, Object> schema = new ProjectTool(() -> null, null, null).getInputSchema();
        Map<String, Object> action = (Map<String, Object>) ((Map<String, Object>) schema.get("properties")).get("action");
        return new LinkedHashSet<>((List<String>) action.get("enum"));
    }

    @Test
    void everyActionNamedInTheWordsOfEachKindIsOfferedByTheProjectTool() {
        Set<String> offered = offeredActions();
        Map<String, Set<String>> notOffered = new LinkedHashMap<>();
        for (Order order : ordersOfTheThreeKinds()) {
            for (String named : namedActions(order.words())) {
                if (!offered.contains(named)) {
                    notOffered.computeIfAbsent(order.kind().name(), key -> new LinkedHashSet<>()).add(named);
                }
            }
        }
        assertEquals(Map.of(), notOffered, "the words name actions the project tool's schema does not offer");
    }

    @Test
    void theWordsOfTheThreeKindsNameAtLeastTheFourActionsTheCheckMustFind() {
        Set<String> named = new LinkedHashSet<>();
        for (Order order : ordersOfTheThreeKinds()) {
            named.addAll(namedActions(order.words()));
        }
        assertTrue(named.containsAll(List.of("sprint_found", "sprint_add", "phase_add", "stage_place", "order_done")), "named actions: " + named);
    }

    @Test
    void theFinderReportsAnActionTheSchemaDoesNotOffer() {
        Set<String> offered = offeredActions();
        Set<String> notOffered = namedActions("call the project tool (action sprint_fund)").stream()
            .filter(named -> !offered.contains(named))
            .collect(Collectors.toSet());
        assertEquals(Set.of("sprint_fund"), notOffered);
    }

    // 28i R1.1 C2c R1: every `<tool> action <name>` of the words of every kind, against the published actions of that tool.

    @TempDir
    Path dir;

    /** `hire action list` names the hire tool, `plan_steps action list` the plan_steps tool; an `action x` with no tool before it is the project tool's. */
    private static final Pattern TOOL_ACTION = Pattern.compile("(?:\\b(hire|plan_steps|project) )?action ([a-z_]+)");

    private static List<String> toolActionsNamed(String text) {
        List<String> named = new java.util.ArrayList<>();
        Matcher matcher = TOOL_ACTION.matcher(text);
        while (matcher.find()) {
            named.add((matcher.group(1) == null ? "project" : matcher.group(1)) + " action " + matcher.group(2));
        }
        return named;
    }

    /** The actions the tool publishes in its input schema; none when the schema has no action property (the hire tool only hires). */
    private Set<String> publishedBy(String tool) {
        Map<String, Object> schema = switch (tool) {
            case "plan_steps" -> new PlanStepsTool(new PlanLedger()).getInputSchema();
            case "hire" -> new HireTool(HostProcesses.system(), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(), () -> null,
                () -> new ToolRegistry()).getInputSchema();
            default -> new ProjectTool(() -> null, null, null).getInputSchema();
        };
        Object action = ((Map<String, Object>) schema.get("properties")).get("action");
        return action == null ? Set.of() : new LinkedHashSet<>((List<String>) ((Map<String, Object>) action).get("enum"));
    }

    private List<String> notPublished(String text) {
        List<String> missing = new java.util.ArrayList<>();
        for (String pair : toolActionsNamed(text)) {
            String[] parts = pair.split(" action ");
            if (!publishedBy(parts[0]).contains(parts[1])) {
                missing.add(pair);
            }
        }
        return missing;
    }

    @Test
    void everyToolActionNamedInTheWordsOfEveryKindIsPublishedByItsTool() {
        Map<String, List<String>> notPublished = new LinkedHashMap<>();
        for (Order.Kind kind : Order.Kind.values()) {
            String words = kind == Order.Kind.RELEASE ? kind.words("28z") : Order.waiting("o1", kind, "28z", How.VIEW, GIVEN).words();
            List<String> missing = notPublished(words);
            if (!missing.isEmpty()) {
                notPublished.put(kind.name(), missing);
            }
        }
        assertEquals(Map.of(), notPublished, "the words name an action their tool does not publish");
    }

    @Test
    void theWordsOfARefreshNameTheStepsToolAndTheProjectActionsItEnters() {
        List<String> named = toolActionsNamed(Order.Kind.REFRESH.words("/plans"));
        assertTrue(named.containsAll(List.of("plan_steps action list", "project action stage_add", "project action stage_place",
            "project action sprint_deliverables")), "named: " + named);
    }

    @Test
    void theFinderReportsAToolActionTheToolDoesNotPublish() {
        assertEquals(List.of("plan_steps action nosuch", "hire action list"),
            notPublished("call (plan_steps action nosuch) and (hire action list) and (plan_steps action list) and the project tool (action order_done)"));
    }
}
