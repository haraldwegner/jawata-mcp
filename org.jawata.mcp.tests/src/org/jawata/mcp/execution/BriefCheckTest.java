package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.access.CommandTable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes 2e W14 (D13 item 6): a brief is checked before the hire starts. Each case writes a brief as a lead writes it, into a
 * temporary folder that stands for a repository, and reads what the check names as not there and what it says it did not judge.
 */
class BriefCheckTest {

    private Path root;

    @BeforeEach
    void aRepository() throws Exception {
        root = Files.createTempDirectory("jawata-brief-check-").toRealPath();
        Files.createDirectories(root.resolve("src-tauri/src"));
        Files.writeString(root.resolve("src-tauri/src/lib.rs"), "fn main() {}\n");
        Files.writeString(root.resolve(CommandTable.FILE), """
            | name | where | command | who | what it is for |
            |---|---|---|---|---|
            | one-test | src-tauri | `cargo test --lib <test name>` | worker | One test. |
            | page-test | . | `bash build/with-node.sh npm test` | worker | The page's tests. |
            """);
    }

    @AfterEach
    void removeTheRepository() throws Exception {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /**
     * One instruction block as a lead writes it. The arguments are JSON, and the cases put this machine's own paths into them: on Windows such
     * a path holds backslashes, which JSON reads as the start of an escape, so the arguments were no JSON there, the check skipped the
     * instruction, and four cases found nothing (the first Windows run of this class, CI run 49524629162). A path is therefore written with
     * forward slashes, which every system reads as the same path.
     */
    private static String instruction(int number, String tool, String arguments) {
        return "INSTRUCTION " + number + "\nTOOL: " + tool + "\nARGUMENTS: " + arguments.replace('\\', '/') + "\n\n";
    }

    /** The check over a brief, with rename_symbol and extract as the engine tools that change code, and one full name the compiler does not find. */
    private BriefCheck.Found check(String brief) {
        return BriefCheck.of(brief, root, tool -> List.of("rename_symbol", "extract").contains(tool),
            name -> name.equals("org.x.Foo#gone") ? Optional.of("the type org.x.Foo has no member named gone") : Optional.empty());
    }

    @Test
    @DisplayName("2e W14: an instruction that edits a file that does not exist is named, with its number and its tool; the same on a file that is there, by a path from the hire's folder, is not")
    void aFileAnInstructionEditsMustBeThere() {
        BriefCheck.Found missing = check("Fix the build.\n\n"
            + instruction(1, "Edit", "{\"file_path\": \"" + root.resolve("src-tauri/src/gone.rs") + "\", \"old_string\": \"a\", \"new_string\": \"b\"}"));
        BriefCheck.Found there = check(instruction(1, "Edit", "{\"file_path\": \"src-tauri/src/lib.rs\", \"old_string\": \"a\", \"new_string\": \"b\"}"));

        assertAll(
            () -> assertEquals(1, missing.missing().size(), missing.missing().toString()),
            () -> assertTrue(missing.missing().get(0).startsWith("INSTRUCTION 1 (Edit): the file " + root.resolve("src-tauri/src/gone.rs") + " does not exist"),
                missing.missing().toString()),
            () -> assertEquals(List.of(), there.missing(), "a file that is there, named from the hire's folder, was read as missing"));
    }

    @Test
    @DisplayName("2e W14: a file an instruction writes whole is not asked for, and what an instruction names after a change is not judged and said so; before the change it is")
    void whatAnInstructionCreatesOrWhatFollowsAChangeIsNotAskedFor() {
        BriefCheck.Found written = check(instruction(1, "Write", "{\"file_path\": \"" + root.resolve("new.rs") + "\", \"content\": \"x\"}")
            + instruction(2, "Edit", "{\"file_path\": \"" + root.resolve("new.rs") + "\", \"old_string\": \"x\", \"new_string\": \"y\"}"));
        BriefCheck.Found afterABuild = check("INSTRUCTION 1\nBUILD: a new file other.rs that greets\nTESTS: it greets\n\n"
            + instruction(2, "Edit", "{\"file_path\": \"" + root.resolve("other.rs") + "\", \"old_string\": \"x\", \"new_string\": \"y\"}"));
        BriefCheck.Found readFirst = check(instruction(1, "mcp__jawata__files", "{\"action\": \"read\", \"path\": \"" + root.resolve("gone.md") + "\"}")
            + instruction(2, "Write", "{\"file_path\": \"" + root.resolve("new.rs") + "\", \"content\": \"x\"}"));

        assertAll(
            () -> assertEquals(List.of(), written.missing(), "a file the brief's own first instruction writes was read as missing"),
            () -> assertTrue(written.notJudged().stream().anyMatch(said -> said.contains("INSTRUCTION 2 and later")), "what follows a change is not said to be left out: "
                + written.notJudged()),
            () -> assertEquals(List.of(), afterABuild.missing(), "a file named after a BUILD instruction was read as missing"),
            () -> assertEquals(1, readFirst.missing().size(), "a file read before any change, and not there, was not named: " + readFirst.missing()),
            () -> assertTrue(readFirst.missing().get(0).contains("INSTRUCTION 1 (files)"), readFirst.missing().toString()));
    }

    @Test
    @DisplayName("2e W14: a full name an engine tool acts on is asked of the compiler: a member the type does not have is named, one the compiler finds or cannot judge is not; a source file an engine tool names by its full path must be there, and one named from a project is left to the engine")
    void aFullNameAnEngineToolActsOnIsAskedOfTheCompiler() {
        BriefCheck.Found gone = check(instruction(1, "mcp__jawata__rename_symbol", "{\"symbol\": \"org.x.Foo#gone\", \"newName\": \"here\"}"));
        BriefCheck.Found found = check(instruction(1, "rename_symbol", "{\"symbol\": \"org.x.Foo#there\", \"newName\": \"here\"}"));
        BriefCheck.Found noFile = check(instruction(1, "extract", "{\"kind\": \"method\", \"filePath\": \"" + root.resolve("org/x/Gone.java") + "\", \"line\": 3}"));
        BriefCheck.Found fromAProject = check(instruction(1, "extract", "{\"kind\": \"method\", \"filePath\": \"org/x/Gone.java\", \"line\": 3}"));

        assertAll(
            () -> assertEquals(List.of("INSTRUCTION 1 (rename_symbol): the type org.x.Foo has no member named gone"), gone.missing()),
            () -> assertEquals(List.of(), found.missing()),
            () -> assertEquals(1, noFile.missing().size(), noFile.missing().toString()),
            () -> assertTrue(noFile.missing().get(0).contains("the file " + root.resolve("org/x/Gone.java") + " does not exist"), noFile.missing().toString()),
            () -> assertEquals(List.of(), fromAProject.missing(), "a path an engine tool reads against its own projects was read against the hire's folder"));
    }

    @Test
    @DisplayName("2e W14: a build or test command of a shell instruction is a row of the repository's table, run in the row's folder; a command that builds nothing is not judged, and a repository without a table judges none and says so")
    void aBuildOrTestCommandIsARowOfTheRepositorysTable() throws Exception {
        String inTheCrate = "\"folder\": \"" + root.resolve("src-tauri") + "\"";
        BriefCheck.Found row = check(instruction(1, "shell", "{\"command\": \"cargo test --lib hire\", " + inTheCrate + "}"));
        BriefCheck.Found noRow = check(instruction(1, "shell", "{\"command\": \"cargo test\", " + inTheCrate + "}"));
        BriefCheck.Found wrongFolder = check(instruction(1, "shell", "{\"command\": \"cargo test --lib hire\", \"folder\": \"" + root + "\"}"));
        BriefCheck.Found plainNpm = check(instruction(1, "shell", "{\"command\": \"npm test\", \"folder\": \"" + root + "\"}"));
        BriefCheck.Found wrapped = check(instruction(1, "shell", "{\"command\": \"bash build/with-node.sh npm test\", \"folder\": \"" + root + "\"}"));
        BriefCheck.Found noBuild = check(instruction(1, "shell", "{\"command\": \"git status --short\", \"folder\": \"" + root + "\"}"));
        BriefCheck.Found later = check(instruction(1, "Edit", "{\"file_path\": \"src-tauri/src/lib.rs\", \"old_string\": \"a\", \"new_string\": \"b\"}")
            + instruction(2, "shell", "{\"command\": \"cargo test\", " + inTheCrate + "}"));
        Path bare = Files.createTempDirectory("jawata-brief-check-no-table-").toRealPath();
        BriefCheck.Found noTable;
        try {
            noTable = BriefCheck.of(instruction(1, "shell", "{\"command\": \"mvn test\", \"folder\": \"" + bare + "\"}"), bare, tool -> false, name -> Optional.empty());
        } finally {
            Files.delete(bare);
        }

        assertAll(
            () -> assertEquals(List.of(), row.missing(), "a row of the table, run in its folder, was refused"),
            () -> assertTrue(noRow.missing().size() == 1 && noRow.missing().get(0).contains("`cargo test` is no row of " + root.resolve(CommandTable.FILE)),
                "a test command that is no row was not named: " + noRow.missing()),
            () -> assertTrue(wrongFolder.missing().size() == 1 && wrongFolder.missing().get(0).contains("which runs in " + root.resolve("src-tauri")),
                "a row run in the wrong folder was not named: " + wrongFolder.missing()),
            () -> assertTrue(plainNpm.missing().size() == 1 && plainNpm.missing().get(0).contains("page-test: `bash build/with-node.sh npm test`"),
                "npm without the table's wrapper was not refused naming the row: " + plainNpm.missing()),
            () -> assertEquals(List.of(), wrapped.missing()),
            () -> assertEquals(List.of(), noBuild.missing(), "a command that builds nothing and runs no test was held to the table"),
            () -> assertEquals(1, later.missing().size(), "a command is the repository's or not also after a change: " + later.missing()),
            () -> assertEquals(List.of(), noTable.missing(), "a repository without a table refused a command"),
            () -> assertTrue(noTable.notJudged().stream().anyMatch(said -> said.contains("mvn test") && said.contains(CommandTable.FILE)),
                "a command that could not be judged is not said: " + noTable.notJudged()));
    }

    @Test
    @DisplayName("2e W14: free text and BUILD lines are not judged: a brief in prose that names a file and a type that are not there is not refused")
    void freeTextIsNotJudged() {
        BriefCheck.Found prose = check("Look at " + root.resolve("gone.md") + " and at org.x.Foo#gone.\n\nINSTRUCTION 1\nBUILD: org.x.New gets a method\nTESTS: it works\n");

        assertEquals(List.of(), prose.missing());
    }
}
