package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-56 (piece E): a hire's record is a file in the engine's runtime folder, and its lead must be able to read it. The access policy file cannot
 * say so (it has no read and write, and the folder differs per workspace), so the check allows a read or a search of that folder, and nothing else:
 * a write, an edit, a call that carries a command, a sibling folder and the policy file itself stay refused.
 */
class AccessCheckRuntimeFolderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Path root;
    private Path home;
    private Path workspace;
    private Path temp;
    private Path runtime;
    private Path proposal;
    private Path otherProposal;
    private Path siblingFolderProposal;
    private Path parentFolderProposal;
    private Path policyFile;

    @BeforeEach
    void layOutTheMachine() throws IOException {
        root = Files.createTempDirectory("jawata-runtime-folder-").toRealPath();
        home = Files.createDirectories(root.resolve("home"));
        workspace = Files.createDirectories(home.resolve("CursorProjects").resolve("projA"));
        temp = Files.createDirectories(root.resolve("scratch"));
        runtime = Files.createDirectories(root.resolve("runtime"));
        proposal = Files.createDirectories(runtime.resolve("proposal-1-ab")).resolve("proposal.md");
        Files.writeString(proposal, "the record of the hire");
        otherProposal = Files.createDirectories(runtime.resolve("proposal-2-cd")).resolve("proposal.md");
        Files.writeString(otherProposal, "another record");
        siblingFolderProposal = Files.createDirectories(root.resolve("runtime-other")).resolve("proposal.md");
        Files.writeString(siblingFolderProposal, "not a record of this engine");
        parentFolderProposal = Files.createDirectories(root.resolve("other")).resolve("proposal.md");
        Files.writeString(parentFolderProposal, "not a record of this engine either");
        policyFile = root.resolve("access-policy.json");
        writePolicy();
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** A policy file that allows the workspace and denies the listed files, as the person's file would. */
    private void writePolicy(Path... denied) throws IOException {
        String deny = Arrays.stream(denied).map(p -> "\"" + slash(p) + "\"").collect(Collectors.joining(","));
        Files.writeString(policyFile, "{\"allow\":[\"${workspace}\"],\"deny\":[" + deny + "],\"environment\":[]}");
    }

    /** A path with forward slashes, which JSON and the policy both read on every system. */
    private static String slash(Path path) {
        return path.toString().replace('\\', '/');
    }

    /** The arguments of a files call of the given action on one path. */
    private static JsonNode filesCall(String action, Path path) {
        return JSON.createObjectNode().put("action", action).put("path", slash(path));
    }

    private AccessCheck check(Supplier<Optional<Path>> runtimeFolder) {
        return new AccessCheck(policyFile, session -> List.of(workspace), home, temp, Optional::empty, runtimeFolder);
    }

    private AccessCheck withRuntime() {
        return check(() -> Optional.of(runtime));
    }

    @Test
    @DisplayName("28hb-56 (K8): a caller that may not read a hire's record is refused it, by a read, by a search of the folder and for a file a search finds; the caller that may is not")
    void onlyACallerThatMayReadsARecord() {
        AccessCheck check = new AccessCheck(policyFile, session -> List.of(workspace), home, temp, Optional::empty, () -> Optional.of(runtime),
            (caller, place) -> "the-lead".equals(caller));

        Optional<String> leadReads = check.refuse("the-lead", filesCall("read", proposal));
        Optional<String> siblingReads = check.refuse("a-sibling-hire", filesCall("read", proposal));
        Optional<String> siblingSearches = check.refuse("a-sibling-hire", JSON.createObjectNode().put("action", "search").put("folder", slash(runtime)));
        boolean leadOpensAFoundFile = check.whileServing("the-lead", () -> AccessCheck.openable().test(proposal));
        boolean siblingOpensAFoundFile = check.whileServing("a-sibling-hire", () -> AccessCheck.openable().test(proposal));

        assertTrue(leadReads.isEmpty(), "the lead of the hire was refused its record: " + leadReads.orElse(""));
        assertTrue(siblingReads.isPresent(), "another hire read a record that is not its to read");
        assertTrue(siblingSearches.isPresent(), "another hire searched the folder of the records");
        assertTrue(leadOpensAFoundFile, "the lead's search could not open the record it found");
        assertTrue(!siblingOpensAFoundFile, "another hire's search opened a record it found");
    }

    @Test
    @DisplayName("28hb-56 (1): a read of a hire's record in the runtime folder is allowed, although the policy file does not list that folder")
    void aLeadMayReadTheRecordOfItsHire() {
        Optional<String> refusal = withRuntime().refuse("session-1", filesCall("read", proposal));

        assertTrue(refusal.isEmpty(), "a read of a hire's record in the runtime folder was refused: " + refusal.orElse(""));
    }

    @Test
    @DisplayName("28hb-56 (2): a search through the runtime folder is allowed")
    void aSearchThroughTheRuntimeFolderIsAllowed() {
        JsonNode search = JSON.createObjectNode().put("action", "search").put("folder", slash(runtime)).put("pattern", "bluebird");

        Optional<String> refusal = withRuntime().refuse("session-1", search);

        assertTrue(refusal.isEmpty(), "a search through the runtime folder was refused: " + refusal.orElse(""));
    }

    @Test
    @DisplayName("28hb-56 (3): a write or an edit of a hire's record stays refused, though the folder is the runtime folder")
    void aWriteOrAnEditOfARecordStaysRefused() {
        AccessCheck check = withRuntime();

        assertAll(
            () -> assertTrue(check.refuse("session-1", filesCall("write", proposal)).isPresent(), "a write of a hire's record was allowed"),
            () -> assertTrue(check.refuse("session-1", filesCall("edit", proposal)).isPresent(), "an edit of a hire's record was allowed"));
    }

    @Test
    @DisplayName("28hb-56 (4): a call that carries a command and names the record is refused, whatever its action")
    void aCallWithACommandIsRefusedEvenOnTheRecord() {
        ObjectNode withCommand = (ObjectNode) filesCall("read", proposal);
        withCommand.put("command", "cat " + slash(proposal));

        Optional<String> refusal = withRuntime().refuse("session-1", withCommand);

        assertTrue(refusal.isPresent(), "a call that carries a command and names a record of a hire was allowed");
    }

    @Test
    @DisplayName("28hb-56 (5): a folder that only starts with the runtime folder's name, or sits beside it, is not the runtime folder")
    void aSiblingFolderIsNotTheRuntimeFolder() {
        AccessCheck check = withRuntime();

        assertAll(
            () -> assertTrue(check.refuse("session-1", filesCall("read", siblingFolderProposal)).isPresent(),
                "a read of a file in a folder named as the runtime folder with a suffix was allowed"),
            () -> assertTrue(check.refuse("session-1", filesCall("read", parentFolderProposal)).isPresent(),
                "a read of a file in a folder beside the runtime folder was allowed"));
    }

    @Test
    @DisplayName("28hb-56 (6): the policy file itself, which sits beside the runtime folder, stays refused")
    void thePolicyFileStaysRefused() {
        Optional<String> refusal = withRuntime().refuse("session-1", filesCall("read", policyFile));

        assertTrue(refusal.isPresent(), "a read of the access policy file was allowed");
    }

    @Test
    @DisplayName("28hb-56 (7): a file the person denied stays denied, even inside the runtime folder")
    void aDeniedRecordStaysDenied() throws IOException {
        writePolicy(proposal);

        Optional<String> refusal = withRuntime().refuse("session-1", filesCall("read", proposal));

        assertTrue(refusal.isPresent(), "a denied record in the runtime folder was allowed");
    }

    @Test
    @DisplayName("28hb-56 (8): a check built without a runtime folder gives no access to the record")
    void withoutARuntimeFolderTheRecordIsRefused() {
        AccessCheck fiveArguments = new AccessCheck(policyFile, session -> List.of(workspace), home, temp, Optional::empty);

        Optional<String> refusal = fiveArguments.refuse("session-1", filesCall("read", proposal));

        assertTrue(refusal.isPresent(), "a check with no runtime folder allowed a read of a record");
    }

    @Test
    @DisplayName("28hb-56 (9): the runtime folder is read at each call: refused while the engine has none, allowed once it has one, with one check object")
    void theRuntimeFolderIsReadAtEachCall() {
        AtomicInteger calls = new AtomicInteger();
        AccessCheck check = check(() -> calls.getAndIncrement() == 0 ? Optional.empty() : Optional.of(runtime));

        Optional<String> first = check.refuse("session-1", filesCall("read", proposal));
        Optional<String> second = check.refuse("session-1", filesCall("read", proposal));

        assertAll(
            () -> assertTrue(first.isPresent(), "the record was allowed before the engine named its runtime folder"),
            () -> assertTrue(second.isEmpty(), "the record was refused once the engine named its runtime folder: " + second.orElse("")));
    }

    @Test
    @DisplayName("28hb-56 (10): while a tool call is served, a file in the runtime folder is openable, a file beside it is not, and a denied file is not")
    void aFileInTheRuntimeFolderIsOpenableWhileServing() throws IOException {
        writePolicy(proposal);
        AccessCheck check = withRuntime();

        boolean inRuntime = check.whileServing("session-1", () -> AccessCheck.openable().test(otherProposal));
        boolean beside = check.whileServing("session-1", () -> AccessCheck.openable().test(siblingFolderProposal));
        boolean denied = check.whileServing("session-1", () -> AccessCheck.openable().test(proposal));

        assertAll(
            () -> assertTrue(inRuntime, "a file in the runtime folder was not openable by the tool call served"),
            () -> assertFalse(beside, "a file beside the runtime folder was openable by the tool call served"),
            () -> assertFalse(denied, "a denied file in the runtime folder was openable by the tool call served"));
    }
}
