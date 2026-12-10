package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-135 (his order 2026-12-08: 'We need to send a warning that not all hires have a working model'): on 2026-12-08 the test manager's hire
 * of the tester was refused deep in a run (the tester had no program stored) and the checkpoint suites never ran. The seats door now says, for
 * each seat of the working chain that is on, what keeps its hire from starting: no program stored, a program this machine does not have, one
 * not installed, one not logged in. A seat that is switched off is not hired, so it is not named.
 */
class SeatChainReadinessTest {

    private static SeatSettings.Seat seat(String name, boolean on) {
        return new SeatSettings.Seat(name, Optional.empty(), "", on, "", Optional.empty(), Optional.of("pm"), "worker", Optional.empty(), "", false,
            false, false, false, "", List.of());
    }

    private static Map<String, String> choice(String seat, String brain) {
        return Map.of("seat", seat, "brain", brain, "model", "");
    }

    /** A seats door holding these seats, stored choices and programs, and nothing else. */
    private static SeatSettings door(List<SeatSettings.Seat> seats, List<Map<String, String>> stored, List<SeatSettings.Brain> programs) {
        return new SeatSettings() {
            @Override public Edited edit(Map<String, String> held, String seat, Change change) {
                throw new UnsupportedOperationException();
            }
            @Override public View seats(Map<String, String> proposed) {
                return new View(seats, List.of(), List.of());
            }
            @Override public List<Brain> brains() {
                return programs;
            }
            @Override public Probe probe(String brain, String model) {
                throw new UnsupportedOperationException("a readiness check makes no paid run");
            }
            @Override public List<ConversationBrain> conversationBrains() {
                return List.of();
            }
            @Override public List<String> conversationModels(String brain) {
                return List.of();
            }
            @Override public Optional<String> check(Map<String, String> proposed) {
                return Optional.empty();
            }
            @Override public List<Map<String, String>> storedSeatChoices() {
                return stored;
            }
            @Override public List<Map<String, Object>> timedProbe(String brain, String model, String prompt, int repeat, boolean keepRunning) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static SeatSettings.Brain program(String id, boolean installed, String login, String loginCommand) {
        return new SeatSettings.Brain(id, id + " label", installed, login, installed ? Optional.empty() : Optional.of("command not found"), loginCommand,
            Optional.empty(), true, true, false);
    }

    @Test
    @DisplayName("28hb-135: each seat of the working chain that is on says what keeps its hire from starting, and a ready seat says nothing")
    void eachSeatOfTheChainSaysWhatKeepsItsHireFromStarting() {
        SeatSettings seats = door(
            List.of(seat("pm", true), seat("chief-engineer", true), seat("senior-developer", false), seat("developer", true), seat("test-manager", true),
                seat("tester", true), seat("observer", true), seat("debugger", true)),
            List.of(choice("pm", "claude-code"), choice("chief-engineer", "claude-code"), choice("developer", "cursor"), choice("test-manager", "claude-code"),
                choice("observer", "codex"), choice("debugger", "gone")),
            List.of(program("claude-code", true, "loggedIn", "claude login"), program("cursor", true, "notLoggedIn", "cursor-agent login"),
                program("codex", false, "unknown", "codex login")));

        Map<String, String> readiness = seats.chainReadiness();

        assertAll(
            () -> assertEquals(List.of("pm", "chief-engineer", "developer", "test-manager", "tester", "observer"), List.copyOf(readiness.keySet()),
                "not the seats of the working chain that are on, in the chain's order"),
            () -> assertEquals("", readiness.get("pm"), "a seat whose program is installed and logged in was named"),
            () -> assertEquals("", readiness.get("test-manager"), "a seat whose program is installed and logged in was named"),
            () -> assertTrue(readiness.get("tester").contains("no program"), "a seat with no program stored: " + readiness.get("tester")),
            () -> assertTrue(readiness.get("developer").contains("not logged in") && readiness.get("developer").contains("cursor-agent login"),
                "a seat whose program is not logged in, with how to log in: " + readiness.get("developer")),
            () -> assertTrue(readiness.get("observer").contains("not installed") && readiness.get("observer").contains("command not found"),
                "a seat whose program is not installed, with the program's own words: " + readiness.get("observer")));
    }

    @Test
    @DisplayName("28hb-135: a stored program this machine does not list is named as such")
    void aProgramThisMachineDoesNotListIsNamed() {
        SeatSettings seats = door(List.of(seat("pm", true)), List.of(choice("pm", "gone")), List.of(program("claude-code", true, "loggedIn", "")));

        assertTrue(seats.chainReadiness().get("pm").contains("gone"), "a program the machine does not list: " + seats.chainReadiness());
    }
}
