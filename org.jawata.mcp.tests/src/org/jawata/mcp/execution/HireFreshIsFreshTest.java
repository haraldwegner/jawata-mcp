package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-249 (R-A12): a hire that asks for a fresh start is not given the name of an agent that has ended. The part of the row that concerns the brief
 * and the session wording of a fresh hire is in HireToolTest, where a full hire runs; this class holds the name picker's side: two hires of one seat in
 * one chat, the first ended before the second begins, are not given one name, and the picker's list is long enough to say how many are taken.
 */
class HireFreshIsFreshTest {

    @Test
    @DisplayName("28hb-249 (a): the second hire of a seat, begun after the first ended and no message of the person between, is not given the first's name")
    void aHireBegunAfterAnEndedOneOfItsSeatIsNotGivenItsName() {
        HireRegistry hires = HireRegistry.shared();
        String chat = "r-a12-chat-names";
        String first;
        try (HireRegistry.Registration one = hires.begin("chief-engineer", "r-a12 first brief", "", chat, Optional.empty())) {
            first = one.name();
        }
        String second;
        try (HireRegistry.Registration two = hires.begin("chief-engineer", "r-a12 second brief", "", chat, Optional.empty())) {
            second = two.name();
        }

        int names = HireNames.shared().names().size();
        System.out.println("R-A12 NAMES size=" + names + " first=" + first + " second=" + second);
        assertAll(
            () -> assertTrue(!first.isEmpty(), "CONTROL: the first hire has no name"),
            () -> assertNotEquals(first, second, "the second hire was given the name of the first, which had ended"),
            () -> assertTrue(names > 100, "CONTROL: the picker's list holds only " + names + " names"));
    }

    @Test
    @DisplayName("28hb-249 (a): when the list of names is used up the next name carries a number, so it is not one already given")
    void whenAllNamesAreTakenTheNextCarriesANumber() {
        HireNames picker = new HireNames();
        int size = picker.names().size();
        String chat = "r-a12-chat-used-up";
        String firstOfRound = picker.assign(chat);
        for (int i = 1; i < size; i++) {
            picker.assign(chat);
        }
        String again = picker.assign(chat);

        assertEquals(firstOfRound + " 2", again, "the name after the last of the list is not the first with a number");
    }
}
