package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes 2e W13 and W14 (D13 item 6): a repository's table of its build and test commands, as the engine reads it. The table of each
 * case is written into a temporary folder that stands for a repository's root.
 */
class CommandTableTest {

    private static final String TABLE = """
        # The commands of a repository

        Words before the table are not read.

        | name | where | command | who | what it is for |
        |---|---|---|---|---|
        | one-test | src-tauri | `cargo test --lib <test name or a part of it>` | worker | One test. |
        | page-test | . | `bash build/with-node.sh npm test` | worker | The page's tests. |
        | worktree-build | `<folder>` | `./mvnw -q package -Djawata.studio=<the studio checkout>` | worker | A build in a worktree. |
        | piped | . | `ls | wc -l` | worker | A command with a bar in it. |

        A second table is not read:

        | name | command |
        |---|---|
        | not-a-row | `cargo test` |
        """;

    private Path root;

    @BeforeEach
    void aRepositoryWithATable() throws Exception {
        root = Files.createTempDirectory("jawata-command-table-").toRealPath();
        Files.writeString(root.resolve(CommandTable.FILE), TABLE);
        Files.createDirectories(root.resolve("src-tauri/src"));
    }

    @AfterEach
    void removeTheRepository() throws Exception {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    @Test
    @DisplayName("2e W14: the table is found from any folder of the repository, its rows are read by the header's columns, a bar inside backticks stays in its cell, and a second table is not read")
    void theTableIsReadFromAnyFolderOfTheRepository() {
        Optional<CommandTable> fromBelow = CommandTable.of(root.resolve("src-tauri/src"));
        List<String> names = fromBelow.map(table -> table.rows().stream().map(CommandTable.Row::name).toList()).orElse(List.of());

        assertAll(
            () -> assertTrue(fromBelow.isPresent(), "the table of the repository was not found from a folder below its root"),
            () -> assertEquals(root, fromBelow.get().root()),
            () -> assertEquals(List.of("one-test", "page-test", "worktree-build", "piped"), names),
            () -> assertEquals("cargo test --lib <test name or a part of it>", fromBelow.get().rows().get(0).command(), "the backticks are not part of the command"),
            () -> assertEquals("src-tauri", fromBelow.get().rows().get(0).where()),
            () -> assertEquals("ls | wc -l", fromBelow.get().rows().get(3).command(), "a bar inside backticks split the cell"),
            () -> assertEquals(Optional.empty(), CommandTable.of(root.getParent().resolve("no-such-repository-" + System.nanoTime())),
                "a folder with no table above it has one"));
    }

    @Test
    @DisplayName("2e W14: a command is a row when it is the row's text with every angle bracket filled in; spaces do not matter, an empty filling does")
    void aCommandIsARowWhenItsAngleBracketsAreFilledIn() {
        CommandTable.Row oneTest = CommandTable.of(root).orElseThrow().rows().get(0);

        assertAll(
            () -> assertTrue(oneTest.isWritten("cargo test --lib the_leads_correct")),
            () -> assertTrue(oneTest.isWritten("  cargo   test --lib   hire  "), "more spaces made it another command"),
            () -> assertFalse(oneTest.isWritten("cargo test --lib"), "the angle bracket was left empty"),
            () -> assertFalse(oneTest.isWritten("cargo test"), "a wider command was read as the row"),
            () -> assertFalse(oneTest.isWritten("cd src-tauri && cargo test --lib hire"), "a command with more in front was read as the row"));
    }

    @Test
    @DisplayName("2e W14: a command that is no row is refused naming the table and its rows; a row run in another folder than its own is refused naming both; a row whose folder is to be filled in runs anywhere")
    void aCommandThatIsNoRowOrRunsInTheWrongFolderIsRefused() {
        CommandTable table = CommandTable.of(root).orElseThrow();
        Optional<String> noRow = table.refusal("cargo test", root);
        Optional<String> wrongFolder = table.refusal("cargo test --lib hire", root);

        assertAll(
            () -> assertEquals(Optional.empty(), table.refusal("cargo test --lib hire", root.resolve("src-tauri")), "a row in its own folder was refused"),
            () -> assertTrue(noRow.orElse("").contains("is no row of " + root.resolve(CommandTable.FILE)), "the refusal does not name the table: " + noRow),
            () -> assertTrue(noRow.orElse("").contains("one-test: `cargo test --lib <test name or a part of it>` (in src-tauri)"),
                "the refusal does not list the rows with their folders: " + noRow),
            () -> assertTrue(wrongFolder.orElse("").contains("which runs in " + root.resolve("src-tauri")) && wrongFolder.orElse("").contains("run in " + root),
                "a row run in the wrong folder was not refused naming both folders: " + wrongFolder),
            () -> assertEquals(Optional.empty(), table.refusal("./mvnw -q package -Djawata.studio=/home/someone/jawata-studio", root.resolve("src-tauri")),
                "a row whose folder is to be filled in was held to one folder"),
            () -> assertEquals(Optional.empty(), table.refusal("bash build/with-node.sh npm test", null), "a row was refused where the instruction names no folder"));
    }
}
