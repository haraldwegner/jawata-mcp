package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, R1.1 stage 5 repair, step M7 (audit finding 5, engine half): each window of the three the owner works in reaches its own
 * workspace and nothing of another window's workspace, and a folder in no workspace is refused. The engine's three workspaces never
 * overlap. Every folder is a stand-in under a temporary folder, never a real one.
 */
class TheReachOfEachWindowTest {

    private static final ObjectMapper OM = new ObjectMapper();

    @TempDir
    Path scratch;

    private Path policy;
    private Path a1;
    private Path a2;
    private Path a3;
    private Path a4;
    private Path o1;
    private Path o2;
    private Path o3;
    private Path o4;
    private Path o5;
    private Path q1;
    private Path stray;

    @BeforeEach
    void layOutTheWorkspaces() throws IOException {
        Path root = scratch.toRealPath();
        policy = root.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        a1 = folder(root, "a1");
        a2 = folder(root, "a2");
        a3 = folder(root, "a3");
        a4 = folder(root, "a4");
        o1 = folder(root, "o1");
        o2 = folder(root, "o2");
        o3 = folder(root, "o3");
        o4 = folder(root, "o4");
        o5 = folder(root, "o5");
        q1 = folder(root, "q1");
        stray = folder(root, "stray");
    }

    private static Path folder(Path root, String name) throws IOException {
        return Files.createDirectories(root.resolve("manifest").resolve(name));
    }

    /** The access check of one window's chat session: its declared window folders, and the engine's workspace as the engine loaded it. */
    private AccessCheck reachOf(String session, String window, List<Path> windowFolders, List<Path> engineWorkspace) {
        SessionFolders folders = new SessionFolders();
        folders.declare(session, windowFolders, Optional.empty(), window, windowFolders.get(0).toString());
        return new AccessCheck(policy, s -> folders.workspaceOf(s, engineWorkspace, List.of(), List.of()),
            policy.getParent().resolve("home"), policy.getParent().resolve("scratch"));
    }

    /** True when the session may reach the place: the access check lets the call on. */
    private static boolean reaches(AccessCheck check, String session, Path place) throws IOException {
        return check.refuse(session, OM.readTree("{\"file_path\":" + OM.writeValueAsString(place.resolve("F.java").toString()) + "}")).isEmpty();
    }

    @Test
    @DisplayName("window jawata-dev reaches a1..a4 and is refused o1 and a folder in no workspace")
    void theJawataDevWindowReachesItsWorkspaceOnly() throws IOException {
        String session = "chat-jawata-dev";
        AccessCheck check = reachOf(session, "jawata-dev", List.of(a1, a2), List.of(a1, a2, a3, a4));

        assertAll(
            () -> assertTrue(reaches(check, session, a1), "window jawata-dev must reach a1, its own window folder"),
            () -> assertTrue(reaches(check, session, a2), "window jawata-dev must reach a2, its own window folder"),
            () -> assertTrue(reaches(check, session, a3), "window jawata-dev must reach a3, in its workspace"),
            () -> assertTrue(reaches(check, session, a4), "window jawata-dev must reach a4, in its workspace"),
            () -> assertFalse(reaches(check, session, o1), "window jawata-dev was let through o1, another window's workspace"),
            () -> assertFalse(reaches(check, session, stray), "window jawata-dev was let through a folder in no workspace"));
    }

    @Test
    @DisplayName("window orb-strategy reaches o1..o5 and is refused a1, q1 and a folder in no workspace")
    void theOrbStrategyWindowReachesItsWorkspaceOnly() throws IOException {
        String session = "chat-orb-strategy";
        AccessCheck check = reachOf(session, "orb-strategy", List.of(o1, o2, o3), List.of(o1, o2, o3, o4, o5));

        assertAll(
            () -> assertTrue(reaches(check, session, o1), "window orb-strategy must reach o1, its own window folder"),
            () -> assertTrue(reaches(check, session, o2), "window orb-strategy must reach o2, its own window folder"),
            () -> assertTrue(reaches(check, session, o3), "window orb-strategy must reach o3, its own window folder"),
            () -> assertTrue(reaches(check, session, o4), "window orb-strategy must reach o4, in its workspace"),
            () -> assertTrue(reaches(check, session, o5), "window orb-strategy must reach o5, in its workspace"),
            () -> assertFalse(reaches(check, session, a1), "window orb-strategy was let through a1, another window's workspace"),
            () -> assertFalse(reaches(check, session, q1), "window orb-strategy was let through q1, another window's workspace"),
            () -> assertFalse(reaches(check, session, stray), "window orb-strategy was let through a folder in no workspace"));
    }

    @Test
    @DisplayName("window QuantefaktWeb reaches q1 only and is refused a1, o1 and a folder in no workspace")
    void theQuantefaktWebWindowReachesItsWorkspaceOnly() throws IOException {
        String session = "chat-quantefakt-web";
        AccessCheck check = reachOf(session, "QuantefaktWeb", List.of(q1), List.of(q1));

        assertAll(
            () -> assertTrue(reaches(check, session, q1), "window QuantefaktWeb must reach q1, its own window folder"),
            () -> assertFalse(reaches(check, session, a1), "window QuantefaktWeb was let through a1, another window's workspace"),
            () -> assertFalse(reaches(check, session, o1), "window QuantefaktWeb was let through o1, another window's workspace"),
            () -> assertFalse(reaches(check, session, stray), "window QuantefaktWeb was let through a folder in no workspace"));
    }
}
