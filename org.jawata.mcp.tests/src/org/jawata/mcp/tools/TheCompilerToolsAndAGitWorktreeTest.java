package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes 2e W15 (D13 item 6: each hire that builds does so in its own worktree, on the condition that the jawata tools reach the
 * worktree). This is the measurement D13 asks for before anything is built: a fixture project is loaded, made a git repository, and given a
 * real git worktree beside it in which one class gets a method the main folder does not have. The compiler tools are then asked about that
 * class, first with the worktree only on disk, then with the worktree loaded as a project of its own, with and without its project key.
 * Each answer is printed on a line that opens with {@code WORKTREE-PROBE}, so the run's output is the record.
 */
class TheCompilerToolsAndAGitWorktreeTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TYPE = "com.example.SharedHelper";
    private static final String FILE = "src/main/java/com/example/SharedHelper.java";

    @RegisterExtension
    TestProjectHelper fixtures = new TestProjectHelper();

    private final HostProcesses host = HostProcesses.system();
    private final List<String> said = new ArrayList<>();

    private void git(Path folder, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe"));
        command.addAll(List.of(arguments));
        host.run(HostCommand.of(command).in(folder));
    }

    private void say(String what, Object answer) {
        String line = "WORKTREE-PROBE " + what + ": " + String.valueOf(answer).replaceAll("\\s+", " ");
        said.add(line);
        System.out.println(line.length() > 900 ? line.substring(0, 900) + " ..." : line);
    }

    /** The names of the methods the compiler lists for the class, asked with a project key or with none; or the refusal. */
    private String methods(JdtServiceImpl service, String projectKey) {
        ObjectNode arguments = JSON.createObjectNode().put("typeName", TYPE);
        if (projectKey != null) {
            arguments.put("projectKey", projectKey);
        }
        ToolResponse answer = new GetTypeMembersTool(() -> service).execute(arguments);
        if (!answer.isSuccess()) {
            return "REFUSED " + answer.getError().getCode() + ": " + answer.getError().getMessage();
        }
        List<String> names = new ArrayList<>();
        if (answer.getData() instanceof Map<?, ?> data && data.get("methods") instanceof List<?> rows) {
            for (Object row : rows) {
                names.add(String.valueOf(((Map<?, ?>) row).get("name")));
            }
        }
        return names + " (file: " + (answer.getData() instanceof Map<?, ?> data && data.get("type") instanceof Map<?, ?> type ? type.get("filePath") : "?") + ")";
    }

    private String renamed(JdtServiceImpl service, String member, String newName, String projectKey) {
        ObjectNode arguments = JSON.createObjectNode().put("symbol", TYPE + "#" + member).put("newName", newName);
        if (projectKey != null) {
            arguments.put("projectKey", projectKey);
        }
        ToolResponse answer = new RenameSymbolTool(() -> service, new RefactoringChangeCache(), () -> null).execute(arguments);
        return answer.isSuccess() ? "APPLIED" : "REFUSED " + answer.getError().getCode() + ": " + answer.getError().getMessage();
    }

    @Test
    @DisplayName("2e W15, the measurement: what the compiler tools answer about a class changed in a git worktree, before and after the worktree is loaded as a project of its own")
    void whatTheCompilerToolsAnswerAboutAGitWorktree() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        Path main = fixtures.getTempDirectory().resolve("simple-maven");
        git(main, "init", "-q");
        git(main, "add", "-A");
        git(main, "commit", "-qm", "base");
        Path worktree = fixtures.getTempDirectory().resolve("simple-maven-worktree");
        git(main, "worktree", "add", "--detach", worktree.toString());
        Path inTheWorktree = worktree.resolve(FILE);
        Path inMain = main.resolve(FILE);
        Files.writeString(inTheWorktree, Files.readString(inTheWorktree).replace("public int value() {",
            "public int onlyInTheWorktree() {\n        return 7;\n    }\n\n    public int value() {"));
        say("0 the worktree's file holds the new method on disk", Files.readString(inTheWorktree).contains("onlyInTheWorktree"));
        say("0 project keys before", service.projectKeys());

        // 1: the worktree is only on disk
        String notLoaded = methods(service, null);
        say("1 worktree NOT loaded, no key", notLoaded);

        // 2: the worktree is loaded as a project of its own
        String worktreeKey;
        try {
            long started = System.currentTimeMillis();
            worktreeKey = service.addProject(worktree).projectKey();
            say("2 loading the worktree as a project", "key " + worktreeKey + " after " + (System.currentTimeMillis() - started) + " ms; keys now " + service.projectKeys());
        } catch (Exception refused) {
            say("2 loading the worktree as a project", "FAILED " + refused);
            assertTrue(said.size() > 2, "the probe did not run");
            return;
        }
        String mainKey = service.projectKeys().stream().filter(key -> !key.equals(worktreeKey)).findFirst().orElse("?");
        say("3 projects holding the type", service.projectsHoldingType(TYPE));
        String withTheWorktreesKey = methods(service, worktreeKey);
        String withMainsKey = methods(service, mainKey);
        String withNoKey = methods(service, null);
        say("3 members, worktree's key", withTheWorktreesKey);
        say("3 members, main's key", withMainsKey);
        say("3 members, no key", withNoKey);

        // 4: a rename of the method only the worktree has, with the worktree's key
        String renamedItsOwn = renamed(service, "onlyInTheWorktree", "renamedInTheWorktree", worktreeKey);
        boolean itsOwnInTheWorktree = Files.readString(inTheWorktree).contains("renamedInTheWorktree");
        boolean mainUntouched = !Files.readString(inMain).contains("InTheWorktree");
        say("4 rename onlyInTheWorktree, worktree's key", renamedItsOwn);
        say("4 after it: worktree's file has the new name", itsOwnInTheWorktree);
        say("4 after it: main's file is untouched", mainUntouched);

        // 5: a rename of a method both have, with the worktree's key: which file changes
        String renamedTheShared = renamed(service, "value", "amountInTheWorktree", worktreeKey);
        boolean sharedInTheWorktree = Files.readString(inTheWorktree).contains("amountInTheWorktree");
        boolean sharedInMain = Files.readString(inMain).contains("amountInTheWorktree");
        say("5 rename value, worktree's key", renamedTheShared);
        say("5 after it: worktree's file changed", sharedInTheWorktree);
        say("5 after it: main's file changed", sharedInMain);

        // 6: a rename of the method main still has under its old name, with no key: which project the tool takes
        String renamedWithNoKey = renamed(service, "value", "amountWithNoKey", null);
        say("6 rename value, no key", renamedWithNoKey);
        say("6 after it: worktree's file changed", Files.readString(inTheWorktree).contains("amountWithNoKey"));
        say("6 after it: main's file changed", Files.readString(inMain).contains("amountWithNoKey"));

        // 7: the worktree is taken out again
        say("7 removing the worktree's project", service.removeProject(worktreeKey) + "; keys now " + service.projectKeys());
        git(main, "worktree", "remove", "--force", worktree.toString());

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(notLoaded.startsWith("[value]"), "a worktree that is only on disk was seen by the compiler: " + notLoaded),
            () -> assertTrue(withTheWorktreesKey.startsWith("[onlyInTheWorktree, value]"),
                "loaded as a project and asked with its key, the worktree's class was not answered as the worktree has it: " + withTheWorktreesKey),
            () -> assertTrue(withMainsKey.startsWith("[value]"), "asked with main's key, the answer was not main's: " + withMainsKey),
            () -> assertTrue("APPLIED".equals(renamedItsOwn) && itsOwnInTheWorktree && mainUntouched,
                "a rename with the worktree's key did not change the worktree's file and only that: " + renamedItsOwn),
            () -> assertTrue("APPLIED".equals(renamedTheShared) && sharedInTheWorktree && !sharedInMain,
                "a rename of a member both folders have, with the worktree's key, did not stay in the worktree: " + renamedTheShared),
            // MEASURED 2026-12-14, a hazard and not a wish: with two projects that hold the type, a call without a key is not refused as
            // ambiguous. It is answered by one of the two, and in the measured runs not by the same one for every tool: the members were
            // main's, and the rename went to the worktree's project (its refusal names the worktree's members). Which project a tool
            // takes is not held here, since nothing promises it; held is only that the call is answered without saying that two
            // projects hold the type. If this line goes red, the engine has begun to say so, and the decision in jawata-plans'
            // 2e-W15-evidence.md is to be read again.
            () -> assertTrue(!withNoKey.startsWith("REFUSED") && !renamedWithNoKey.toLowerCase(java.util.Locale.ROOT).contains("ambiguous")
                    && !renamedWithNoKey.contains(worktreeKey),
                "a call without a project key is now refused or says that two projects hold the type: members " + withNoKey + "; rename "
                    + renamedWithNoKey));
    }
}
