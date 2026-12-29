package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The main seat's text (seats/main.md of the studio checkout) names the status call of the project
 * tool, states the form of a status answer (spec D8), and names the Jawata Sprint Dashboard rather
 * than the Project Manager or the Sprint Manager.
 */
class MainSeatStatusRuleTest {

    private static String mainSeatText() {
        String file = System.getProperty("jawata.test.mainseat");
        Path path;
        if (file != null && !file.isBlank()) {
            path = Path.of(file);
        } else {
            String named = System.getProperty("jawata.studio");
            if (named == null || named.isBlank()) {
                fail("the system property jawata.studio is not set: name the studio checkout, which must hold a seats folder and a commands folder");
            }
            Path root = Path.of(named);
            if (!Files.isDirectory(root.resolve("seats")) || !Files.isDirectory(root.resolve("commands"))) {
                fail("the studio checkout named by jawata.studio (" + root + ") must hold a seats folder and a commands folder");
            }
            path = root.resolve("seats").resolve("main.md");
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            fail("the main seat text could not be read from " + path + ": " + e.getMessage());
            return null;
        }
    }

    @Test
    void theTextNamesProjectActionStatus() {
        String text = mainSeatText();
        assertTrue(text.contains("project(action=status)"),
            "the main seat text must name project(action=status): " + text);
    }

    @Test
    void theTextStatesTheFormOfASpecD8StatusAnswer() {
        String lower = mainSeatText().toLowerCase(java.util.Locale.ROOT);
        assertTrue(lower.contains("deliverable"), "the status form must name each deliverable");
        assertTrue(lower.contains("bar"), "the status form must name each deliverable's bar");
        assertTrue(lower.contains("narrat"), "the status form must forbid a narration of hires");
    }

    @Test
    void theTextNamesTheJawataSprintDashboardAndNoOtherName() {
        String text = mainSeatText();
        assertTrue(text.contains("Jawata Sprint Dashboard"),
            "the main seat text must name the Jawata Sprint Dashboard: " + text);
        for (String old : new String[] {"Jawata Project Manager", "Jawata Sprint Manager", "Sprint Manager", "Project Manager"}) {
            assertFalse(text.contains(old), "the main seat text must not name \"" + old + "\"");
        }
    }
}
