package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes: which tool answers make a hire the reading brain's own. On 2026-11-29 a project manager waited on two developers its chief
 * engineer had hired; the wait's "still running" answer was read as a hire the manager had just started, so the developers moved under the
 * manager on the panel and their reports went to the manager instead of the chief engineer waiting for them.
 */
class StartedHiresTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A finished tool call's update as a brain streams it, carrying {@code answer} as its text. */
    private static ObjectNode update(String answer) {
        ObjectNode update = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("status", "completed");
        update.putArray("content").addObject().putObject("content").put("type", "text").put("text", answer);
        return update;
    }

    @Test
    @DisplayName("the hire tool's running answer names the hire the brain started; a hire_wait's running answer names none")
    void onlyTheHireToolsAnswerMakesAHireTheBrainsOwn() {
        ObjectNode hired = update("{\"success\":true,\"data\":{\"hireId\":\"plan-zoe\",\"name\":\"Zoe\",\"state\":\"running\","
            + "\"hirer\":\"chief-engineer\",\"hired\":\"developer\",\"next\":\"call hire_wait\"}}");
        ObjectNode waited = update("{\"success\":true,\"data\":{\"hireId\":\"plan-zoe\",\"state\":\"running\",\"idleSeconds\":3,"
            + "\"stalled\":false,\"soFar\":{\"toolSteps\":1}}}");

        assertAll(
            () -> assertEquals(Optional.of("plan-zoe"), StartedHires.planOf(hired), "the hire call's answer names no hire"),
            () -> assertEquals(Optional.empty(), StartedHires.planOf(waited),
                "a wait on someone else's hire made it the waiter's own: the panel moves it and its report goes to the wrong lead"));
    }
}
