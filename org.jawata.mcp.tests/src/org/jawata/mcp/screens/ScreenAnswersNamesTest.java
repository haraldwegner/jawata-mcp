package org.jawata.mcp.screens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The table of the screens' engine-owned calls (28l S6): the thirteen names, and that each is answered by exactly one of the three answerers.
 */
class ScreenAnswersNamesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The ten calls group 1 answers, and the three group 2 answers the engine still owns. */
    private static final Set<String> THIRTEEN = Set.of(
        "seatsView", "seatChange", "brainsStatus", "brainProbe", "conversationBrains", "conversationModels",
        "knowledgeStatus", "experienceVerb", "fieldStatus", "fieldSetSilence",
        "brainConnect", "seatConfigSave", "seatConfigApply");

    /** A stand-in engine that answers nothing: the names are read without a call. */
    private static final class Silent implements ToolCalls {
        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            return ToolResponse.error("TEST", "not called", "names are read without a call");
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    /** A stand-in seat settings that answers nothing: the names are read without a call. */
    private static SeatSettings silentSeats() {
        InvocationHandler none = (proxy, method, args) -> {
            throw new UnsupportedOperationException(method.getName());
        };
        return (SeatSettings) Proxy.newProxyInstance(SeatSettings.class.getClassLoader(), new Class<?>[] {SeatSettings.class}, none);
    }

    private static ScreenAnswers screen() {
        return new ScreenAnswers(silentSeats(), new Silent());
    }

    @Test
    void namesAreExactlyTheThirteenCalls() {
        assertEquals(THIRTEEN, screen().names());
    }

    @Test
    void eachNameIsAnsweredByExactlyOneHelper() {
        Silent tools = new Silent();
        SeatSettings seats = silentSeats();
        List<Set<String>> helpers = List.of(
            new SeatScreenAnswers(seats).names(),
            new MemoryScreenAnswers(tools).names(),
            new ConfigScreenAnswers(seats).names());
        for (String name : THIRTEEN) {
            long owners = helpers.stream().filter(names -> names.contains(name)).count();
            assertEquals(1L, owners, name + " is answered by exactly one helper");
        }
        long total = helpers.stream().mapToLong(Set::size).sum();
        assertEquals(13L, total, "the helpers together name thirteen calls, none twice");
    }

    @Test
    void theTwoHealthCallsAreNoLongerTheEnginesToAnswer() {
        ScreenAnswers screen = screen();
        for (String name : List.of("resolutionStatus", "engineVersions")) {
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> screen.answer(name, JSON.createObjectNode()));
            assertTrue(refused.getMessage().contains(name), refused.getMessage());
        }
    }

    @Test
    void anUnknownNameIsRefused() {
        ScreenAnswers screen = screen();
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> screen.answer("nobody", JSON.createObjectNode()));
        assertTrue(refused.getMessage().contains("nobody"), refused.getMessage());
    }
}
