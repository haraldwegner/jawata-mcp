package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The table of the named seat categories: what @editors and @readers expand to, how a tool added to a category reaches the seats, and what the table refuses.
 */
class SeatCategoriesTest {

    @Test
    @DisplayName("standard expands @editors to the four writers sorted, and @readers to Read, Glob, Grep in that order, and returns one shared instance")
    void standardExpandsTheTwoCategories() {
        SeatCategories standard = SeatCategories.standard();
        assertAll(
            () -> assertEquals(List.of("Edit", "MultiEdit", "NotebookEdit", "Write"), standard.expand(List.of("@editors"))),
            () -> assertEquals(List.of("Read", "Glob", "Grep"), standard.expand(List.of("@readers"))),
            () -> assertSame(standard, SeatCategories.standard()));
    }

    @Test
    @DisplayName("a category entry is replaced at its place, and a name already listed earlier is dropped")
    void expandKeepsPlaceAndDropsRepeats() {
        SeatCategories standard = SeatCategories.standard();
        assertAll(
            () -> assertEquals(List.of("search_symbols", "Read", "Glob", "Grep", "Edit"),
                standard.expand(List.of("search_symbols", "@readers", "Edit"))),
            () -> assertEquals(List.of("Edit", "MultiEdit", "NotebookEdit", "Write"),
                standard.expand(List.of("Edit", "@editors"))));
    }

    @Test
    @DisplayName("an unknown category throws IllegalArgumentException with the message unknown category @nope")
    void unknownCategoryIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
            () -> SeatCategories.standard().expand(List.of("@nope")));
        assertEquals("unknown category @nope", refused.getMessage());
    }

    @Test
    @DisplayName("a tool added to a category reaches exactly the seats that name that category")
    void addedToolReachesOnlyItsSeats() {
        Map<String, List<String>> first = new LinkedHashMap<>();
        first.put("coders", List.of("a", "b"));
        first.put("viewers", List.of("v"));
        SeatCategories before = SeatCategories.of(first);
        assertAll(
            () -> assertEquals(List.of("a", "b"), before.expand(List.of("@coders"))),
            () -> assertEquals(List.of("a", "b", "x"), before.expand(List.of("@coders", "x"))),
            () -> assertEquals(List.of("v"), before.expand(List.of("@viewers"))));

        Map<String, List<String>> second = new LinkedHashMap<>();
        second.put("coders", List.of("a", "b", "c"));
        second.put("viewers", List.of("v"));
        SeatCategories after = SeatCategories.of(second);
        assertAll(
            () -> assertEquals(List.of("a", "b", "c"), after.expand(List.of("@coders"))),
            () -> assertEquals(List.of("a", "b", "c", "x"), after.expand(List.of("@coders", "x"))),
            () -> assertEquals(List.of("v"), after.expand(List.of("@viewers"))));
    }

    @Test
    @DisplayName("two seats naming @editors through standard hold the identical four names, and the table knows exactly editors and readers")
    void twoSeatsSeeOneTable() {
        List<String> seatOne = SeatCategories.standard().expand(List.of("@editors"));
        List<String> seatTwo = SeatCategories.standard().expand(List.of("@editors", "Bash"));
        assertAll(
            () -> assertEquals(List.of("Edit", "MultiEdit", "NotebookEdit", "Write"), seatOne),
            () -> assertEquals(seatOne, seatTwo.subList(0, 4)),
            () -> org.junit.jupiter.api.Assertions.assertTrue(SeatCategories.standard().knows("editors")),
            () -> org.junit.jupiter.api.Assertions.assertTrue(SeatCategories.standard().knows("readers")),
            () -> org.junit.jupiter.api.Assertions.assertFalse(SeatCategories.standard().knows("coders")));
    }

    @Test
    @DisplayName("of refuses a blank category key, and a change to the map passed in does not change the expansion")
    void tableRefusesBlankKeyAndCannotBeChanged() {
        assertThrows(IllegalArgumentException.class,
            () -> SeatCategories.of(Map.of(" ", List.of("a"))));

        Map<String, List<String>> source = new LinkedHashMap<>();
        source.put("coders", new ArrayList<>(List.of("a", "b")));
        SeatCategories table = SeatCategories.of(source);
        source.put("coders", List.of("z"));
        assertEquals(List.of("a", "b"), table.expand(List.of("@coders")));
    }
}
