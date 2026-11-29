package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 28h-bugfixes D1, step 1.3: the engine's one door to a role's text. The release's text lies in the seats folder itself, which the studio
 * writes at every start; the person's own text, when they chose one, lies in {@code own/} beside it and wins. Nothing has to guess whether a
 * file was edited, and an engine or a studio from before this door still reads the folder's own files, which hold the release's text.
 */
class RoleDoorTest {

    private static final String RELEASE = "---\nname: chief-engineer\ntools: [hire, lookup]\n---\nThe release's chief engineer.\n";
    private static final String OWN = "---\nname: chief-engineer\ntools: [lookup]\n---\nThe person's own chief engineer.\n";
    private static final String DEVELOPER = "---\nname: developer\ntools: [rename_symbol]\n---\nThe release's developer.\n";

    @TempDir
    Path folder;

    @BeforeEach
    void releaseTexts() throws IOException {
        Files.writeString(folder.resolve("chief-engineer.md"), RELEASE);
        Files.writeString(folder.resolve("developer.md"), DEVELOPER);
    }

    private SeatFiles.SeatFile seat(SeatFiles.Listing listing, String name) {
        return listing.seats().stream().filter(seat -> seat.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void aRolesOwnTextIsReadBeforeTheReleasesText() throws IOException {
        Path own = Files.createDirectories(folder.resolve(SeatFiles.OWN_FOLDER)).resolve("chief-engineer.md");
        Files.writeString(own, OWN);

        SeatFiles.Listing listing = SeatFiles.read(folder);

        assertEquals(OWN, seat(listing, "chief-engineer").text(), "the person's own text wins over the release's");
        assertEquals(own, seat(listing, "chief-engineer").file(), "and it is named by its own file");
        assertEquals(2, listing.seats().size(), "one role, not two: the own text stands in for the release's " + listing.seats());
        assertTrue(listing.unreadable().isEmpty(), "the own folder is not an unreadable entry: " + listing.unreadable());
    }

    @Test
    void theReleasesTextIsReadWhenThePersonHasNoOwnText() {
        SeatFiles.Listing listing = SeatFiles.read(folder);

        assertEquals(RELEASE, seat(listing, "chief-engineer").text());
        assertEquals(folder.resolve("chief-engineer.md"), seat(listing, "chief-engineer").file());
    }

    @Test
    void theFileOfARoleIsItsOwnTextWhenThereIsOneAndTheReleasesOtherwise() throws IOException {
        assertEquals(folder.resolve("chief-engineer.md"), SeatFiles.fileOf(folder, "chief-engineer"), "no own text: the release's");
        Path own = Files.createDirectories(folder.resolve(SeatFiles.OWN_FOLDER)).resolve("chief-engineer.md");
        Files.writeString(own, OWN);

        assertEquals(own, SeatFiles.fileOf(folder, "chief-engineer"), "an own text: that one");
        assertEquals(folder.resolve("developer.md"), SeatFiles.fileOf(folder, "developer"), "another role keeps the release's");
    }

    /** Step 1.4: the person's settings live in the studio's settings file beside the role texts, and the engine lays them over the text. */
    private static final String SETTINGS = """
        {"seats": {"chief-engineer": {"enabled": false, "brain": "cursor", "model": "fast", "accepts_uncontained_writes": true, "replace_at": "256k",
                   "workflow": {"parent": "pm", "role": "lead", "escalates_to": "main"}}}}
        """;

    @Test
    void theStoredSettingsAreLaidOverTheTextAndNeverWrittenIntoIt() throws IOException {
        Files.writeString(folder.resolve(SeatFiles.SETTINGS_FILE), SETTINGS);

        java.util.Map<String, String> front = seat(SeatFiles.read(folder), "chief-engineer").front();

        assertEquals("false", front.get("enabled"));
        assertEquals("256k", front.get("replace_at"));
        assertEquals("cursor", front.get("brain"));
        assertEquals("fast", front.get("model"));
        assertEquals("true", front.get("accepts_uncontained_writes"), "the word that goes with a program only an instruction holds");
        assertEquals("pm", front.get("parent"));
        assertEquals("lead", front.get("role"));
        assertEquals("main", front.get("escalates_to"));
        assertEquals(RELEASE, Files.readString(folder.resolve("chief-engineer.md")), "the role text on disk is the release's, unchanged");
        assertEquals(null, seat(SeatFiles.read(folder), "developer").front().get("enabled"), "a role with nothing stored is as its text says");
    }

    @Test
    void aStoredSettingReplacesTheLineAnOlderStudioWroteIntoTheText() throws IOException {
        Files.writeString(folder.resolve("chief-engineer.md"), RELEASE.replace("name: chief-engineer\n", "name: chief-engineer\nreplace_at: 768k\n"));
        Files.writeString(folder.resolve(SeatFiles.SETTINGS_FILE), SETTINGS);

        SeatFiles.SeatFile laid = seat(SeatFiles.read(folder), "chief-engineer");

        assertEquals("256k", laid.front().get("replace_at"), "the stored size, not the older line");
        assertEquals(1, laid.text().lines().filter(line -> line.startsWith("replace_at:")).count(), "one size line in the text a hire reads: " + laid.text());
    }

    @Test
    void theHiresOwnReadOfOneRoleFileSeesTheSameSettings() throws IOException {
        Files.writeString(folder.resolve(SeatFiles.SETTINGS_FILE), SETTINGS);

        String text = SeatSettingsService.roleTextLaid(folder.resolve("chief-engineer.md"));

        assertTrue(text.contains("\nreplace_at: 256k\n") && text.contains("\nenabled: false\n"), text);
        assertTrue(text.contains("tools: [hire, lookup]"), "the role's own text is all there: " + text);
    }

    /** What a refusal names: an own text with its date and the release's tools beside it, or the release's text and its file. */
    @Test
    void theRoleTextOfAFileSaysWhetherItIsTheReleasesOrTheOwnAndWhatTheReleaseLists() throws IOException {
        Path own = Files.createDirectories(folder.resolve(SeatFiles.OWN_FOLDER)).resolve("chief-engineer.md");
        Files.writeString(own, OWN);
        Files.setLastModifiedTime(own, java.nio.file.attribute.FileTime.from(java.time.Instant.parse("2026-11-19T10:00:00Z")));

        org.jawata.mcp.learn.RoleText ofTheOwn = SeatSettingsService.roleTextOf(own);
        org.jawata.mcp.learn.RoleText ofTheRelease = SeatSettingsService.roleTextOf(folder.resolve("developer.md"));

        assertEquals(java.util.Optional.of("2026-11-19"), ofTheOwn.ownSince(), "the own text's date");
        assertEquals(java.util.Set.of("hire", "lookup"), ofTheOwn.releaseTools(), "the tools the release's text of the role lists");
        assertEquals(own.toString(), ofTheOwn.file());
        assertTrue(ofTheRelease.ownSince().isEmpty(), "a release text has no own date");
        assertEquals(folder.resolve("developer.md").toString(), ofTheRelease.file());
    }

    /** The observer is found beside a worker's role file; a worker on its own text must still find the observer of the seats folder. */
    @Test
    void aRoleBesideAWorkerOnItsOwnTextIsReadThroughTheDoor() throws IOException {
        Path own = Files.createDirectories(folder.resolve(SeatFiles.OWN_FOLDER)).resolve("chief-engineer.md");
        Files.writeString(own, OWN);

        assertEquals(folder.resolve("developer.md"), SeatFiles.beside(own, "developer"), "beside an own text: the folder's role");
        assertEquals(folder.resolve("developer.md"), SeatFiles.beside(folder.resolve("chief-engineer.md"), "developer"),
            "beside a release text: the same");
    }
}
