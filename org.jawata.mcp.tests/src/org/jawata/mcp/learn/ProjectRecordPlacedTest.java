package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.engine.JawataEngine;
import org.jawata.mcp.engine.SettingKeys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 1.3 part B1b: the host hands the engine the plans folder, and the engine's record is kept in project-control.json there. */
class ProjectRecordPlacedTest {

    private static final String NO_FOLDER = "engine folder: no plans folder handed over";

    @TempDir
    Path scratch;

    private static PlannedStep checked(String title) {
        return new PlannedStep(title, "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false);
    }

    @Test
    @DisplayName("with the setting naming an existing folder the engine's record saves to project-control.json in it and says so")
    void theRecordIsKeptInThePlansFolder() throws IOException {
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of("jawata.plans.folder", plans.toString()));
        assertEquals("jawata.plans.folder", SettingKeys.PLANS_FOLDER.name(), "the key the hosts set");

        ProjectRecord record = JawataEngine.projectRecordFor(host);
        record.addSprint("28i");
        record.ledger().openSprint("plan", "", List.of(checked("A")));

        assertEquals("plans folder", record.fileState());
        assertTrue(Files.isRegularFile(plans.resolve("project-control.json")), "the record is saved in the plans folder");
        assertTrue(Files.readString(plans.resolve("project-control.json")).contains("28i"), "it holds the sprint");
        assertFalse(Files.exists(host.directories().workspaceRoot().orElseThrow().resolve("plan-ledger.json")), "the engine's folder keeps no ledger file");
    }

    @Test
    @DisplayName("with the setting absent the record's file is the engine folder's, as today, and the state says no plans folder was handed over")
    void withNoSettingTheFileIsTheEngineFolders() {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of());

        ProjectRecord record = JawataEngine.projectRecordFor(host);
        record.ledger().openSprint("plan", "", List.of(checked("A")));

        assertEquals(NO_FOLDER, record.fileState());
        assertTrue(Files.isRegularFile(host.directories().workspaceRoot().orElseThrow().resolve("plan-ledger.json")));
    }

    @Test
    @DisplayName("with the setting naming a folder that does not exist the same holds, and the folder is not made")
    void aFolderThatDoesNotExistIsNotUsed() {
        Path missing = scratch.resolve("missing");
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(SettingKeys.PLANS_FOLDER.name(), missing.toString()));

        ProjectRecord record = JawataEngine.projectRecordFor(host);
        record.ledger().openSprint("plan", "", List.of(checked("A")));

        assertEquals(NO_FOLDER, record.fileState());
        assertTrue(Files.isRegularFile(host.directories().workspaceRoot().orElseThrow().resolve("plan-ledger.json")));
        assertFalse(Files.exists(missing), "the named folder was not made");
    }
}
