package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The project tool answers to the actions of its published list and to no other: a word its description mentions or its code once knew, and
 * the published list lacks, is refused as an unknown action; and an action the list holds is never refused as unknown.
 */
@SuppressWarnings("unchecked")
class ProjectToolActionListTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ACTIONS_LINE = Pattern.compile("ACTIONS: ([a-z_, ]+)\\.");
    private static final Pattern BULLET = Pattern.compile("(?m)^\\s*- ([a-z_]+)\\s");

    private static ProjectTool tool() {
        return new ProjectTool(() -> null, null, ProjectRecord.inMemory());
    }

    private static List<String> published() {
        Map<String, Object> action = (Map<String, Object>) ((Map<String, Object>) tool().getInputSchema().get("properties")).get("action");
        return (List<String>) action.get("enum");
    }

    /** The words the ACTIONS line of the description names. */
    private static Set<String> namedByTheActionsLine() {
        Set<String> words = new LinkedHashSet<>();
        Matcher line = ACTIONS_LINE.matcher(tool().getDescription());
        while (line.find()) {
            for (String word : line.group(1).split(",")) {
                words.add(word.strip());
            }
        }
        return words;
    }

    /** The words of the ACTIONS line of the description, and the word each paragraph of the description opens with. */
    private static Set<String> mentionedByTheDescription() {
        Set<String> words = new LinkedHashSet<>(namedByTheActionsLine());
        Matcher bullet = BULLET.matcher(tool().getDescription());
        while (bullet.find()) {
            words.add(bullet.group(1));
        }
        return words;
    }

    /** What the tool answers to the action with a minimal set of arguments, over a record of its own. */
    private static String answerTo(String action) {
        ObjectNode arguments = JSON.createObjectNode().put("action", action).put("sprint", "s").put("stage", "x").put("name", "x");
        ToolResponse answer;
        try {
            answer = tool().execute(arguments);
        } catch (RuntimeException reachedTheAction) {
            return "(the action ran: " + reachedTheAction + ")";
        }
        return answer.isSuccess() ? "(success)" : answer.getError().getMessage();
    }

    private static boolean refusedAsUnknown(String action) {
        return answerTo(action).contains("Unknown action '" + action + "'");
    }

    @Test
    @DisplayName("every candidate word that is not in the published action list is refused as an unknown action, and every word the list holds is not")
    void theToolAnswersToNoActionItsListLacks() {
        List<String> published = published();
        Set<String> candidates = new LinkedHashSet<>(published);
        candidates.addAll(mentionedByTheDescription());
        candidates.add("stage_put");
        Map<String, String> unlistedAndAnswered = new LinkedHashMap<>();
        Map<String, String> listedAndUnknown = new LinkedHashMap<>();
        for (String candidate : candidates) {
            boolean unknown = refusedAsUnknown(candidate);
            if (!published.contains(candidate) && !unknown) {
                unlistedAndAnswered.put(candidate, answerTo(candidate));
            }
            if (published.contains(candidate) && unknown) {
                listedAndUnknown.put(candidate, answerTo(candidate));
            }
        }

        assertAll(
            () -> assertEquals(Map.of(), unlistedAndAnswered, "the tool answers to an action its list lacks"),
            () -> assertEquals(Map.of(), listedAndUnknown, "the tool refuses an action its list holds as unknown"),
            () -> assertTrue(candidates.containsAll(published), "the CONTROL: every published action was tried"),
            () -> assertTrue(candidates.contains("stage_put"), "the CONTROL: the near-miss spelling was tried"),
            () -> assertTrue(refusedAsUnknown("stage_put"), "the near-miss spelling stage_put is no action"));
    }

    @Test
    @DisplayName("the tool's published action list contains stage_place")
    void thePublishedListHoldsStagePhase() {
        assertTrue(published().contains("stage_place"), String.valueOf(published()));
    }

    @Test
    @DisplayName("the description's ACTIONS line names every action of the list that is not his command, stage_place among them, and the description has a paragraph for stage_place that names what it needs and says it marks nothing")
    void theDescriptionNamesStagePhase() {
        Set<String> named = namedByTheActionsLine();
        Set<String> agentActions = new LinkedHashSet<>(published());
        agentActions.removeAll(ProjectRecord.HIS_COMMANDS);
        Matcher paragraph = Pattern.compile("(?s)- stage_place\\s+—(.*?)(?=\\n\\s*- [a-z_]+\\s|\\n\\n)").matcher(tool().getDescription());
        boolean hasParagraph = paragraph.find();

        assertAll(
            () -> assertFalse(named.isEmpty(), "the CONTROL: the description has an ACTIONS line"),
            () -> assertEquals(agentActions, named, "the ACTIONS line of the description and the published agent actions differ"),
            () -> assertTrue(hasParagraph, "no paragraph of the description opens with - stage_place"),
            () -> assertTrue(hasParagraph && paragraph.group(1).contains("Needs: sprint, stage") && paragraph.group(1).contains("phase")
                && paragraph.group(1).contains("marks nothing"), hasParagraph ? paragraph.group(1) : "(no paragraph)"));
    }

    @Test
    @DisplayName("the descriptions of the parameters stage and phase say that stage_place uses them")
    void theParametersSayStagePhaseUsesThem() {
        Map<String, Object> properties = (Map<String, Object>) tool().getInputSchema().get("properties");
        Map<String, Object> stage = (Map<String, Object>) properties.get("stage");
        Map<String, Object> phase = (Map<String, Object>) properties.get("phase");

        assertAll(
            () -> assertTrue(stage != null && String.valueOf(stage.get("description")).contains("stage_place"), "stage: " + stage),
            () -> assertTrue(phase != null && String.valueOf(phase.get("description")).contains("stage_place"), "phase: " + phase));
    }
}
