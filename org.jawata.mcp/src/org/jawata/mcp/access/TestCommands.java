package org.jawata.mcp.access;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 28h z31: which command lines run more than a single test. Each command of the line is judged by the program it starts, so a line that only
 * mentions a test run is not one. A build tool counts when it would run its tests and no single test is named. This reads what is written: a
 * script it does not know by name can still run anything.
 */
public final class TestCommands {

    /**
     * Words in front of a program that only change how it runs. {@code with-node.sh} is the script jawata-studio's and jawata-chat's command
     * tables put in front of every command that needs Node (28h-bugfixes 2e W13): what it runs is the command after it. {@code flock} is in
     * front of the engine's build row; it names the file it locks before the command it runs ({@link #programAt}).
     */
    private static final List<String> WRAPPERS = List.of("timeout", "nice", "nohup", "env", "time", "stdbuf", "command", "exec", "xargs", "with-node.sh",
        "flock");

    private static final List<String> MAVEN_GOALS = List.of("test", "verify", "install", "package", "integration-test", "deploy");

    private TestCommands() {
    }

    /** Whether the command line runs more than a single test. */
    public static boolean runsMoreThanOneTest(String command) {
        return Shell.commands(command).stream().anyMatch(TestCommands::wider);
    }

    private static boolean wider(List<String> words) {
        int at = programAt(words);
        if (at >= words.size()) {
            return false;
        }
        String program = name(words.get(at));
        List<String> rest = words.subList(at + 1, words.size());
        if (program.equals("run-suite.sh") || program.equals("release-gate.sh")) {
            return true;
        }
        if (program.startsWith("jawata-hook-guard")) {
            int split = rest.indexOf("--");
            return split >= 0 && wider(rest.subList(split + 1, rest.size()));
        }
        List<String> plain = rest.stream().filter(word -> !word.startsWith("-")).toList();
        return switch (program) {
            case "bash", "sh", "zsh", "cmd", "cmd.exe", "powershell", "pwsh" -> shellRuns(rest, TestCommands::wider);
            case "mvn", "mvnw", "mvnd" -> rest.stream().anyMatch(MAVEN_GOALS::contains)
                    && rest.stream().noneMatch(word -> word.startsWith("-Dtest=") || word.startsWith("-Dit.test=")
                            || word.equals("-DskipTests") || word.equals("-DskipTests=true") || word.equals("-Dmaven.test.skip=true"));
            case "gradle", "gradlew" -> rest.stream().anyMatch(word -> word.matches("(.*:)?(test|check|build)"))
                    && !rest.contains("--tests") && !(rest.contains("-x") && rest.contains("test"));
            case "cargo" -> !plain.isEmpty() && plain.get(0).equals("test") && !hasFilter(rest);
            case "npm", "yarn", "pnpm" -> !plain.isEmpty()
                    && (plain.get(0).equals("test") || plain.get(0).equals("run") && plain.size() > 1 && plain.get(1).startsWith("test"));
            case "pytest" -> plain.isEmpty() && !rest.contains("-k");
            case "go" -> !plain.isEmpty() && plain.get(0).equals("test") && !rest.contains("-run");
            case "node" -> rest.contains("--test") && plain.isEmpty();
            case "java" -> rest.contains("-runTests") && rest.stream().noneMatch(word -> word.startsWith("-Djawata.test.classlist="));
            default -> false;
        };
    }

    /** Whether the command line names a single test to run, or runs one test by name. */
    private static boolean single(List<String> words) {
        int at = programAt(words);
        if (at >= words.size()) {
            return false;
        }
        String program = name(words.get(at));
        List<String> rest = words.subList(at + 1, words.size());
        if (program.startsWith("jawata-hook-guard")) {
            int split = rest.indexOf("--");
            return split >= 0 && single(rest.subList(split + 1, rest.size()));
        }
        List<String> plain = rest.stream().filter(word -> !word.startsWith("-")).toList();
        return switch (program) {
            case "bash", "sh", "zsh", "cmd", "cmd.exe", "powershell", "pwsh" -> shellRuns(rest, TestCommands::single);
            case "mvn", "mvnw", "mvnd" -> rest.stream().anyMatch(MAVEN_GOALS::contains)
                    && rest.stream().anyMatch(word -> word.startsWith("-Dtest=") || word.startsWith("-Dit.test="))
                    && rest.stream().noneMatch(word -> word.equals("-DskipTests") || word.equals("-DskipTests=true") || word.equals("-Dmaven.test.skip=true"));
            case "gradle", "gradlew" -> rest.stream().anyMatch(word -> word.matches("(.*:)?(test|check|build)"))
                    && rest.contains("--tests") && !(rest.contains("-x") && rest.contains("test"));
            case "cargo" -> !plain.isEmpty() && plain.get(0).equals("test") && hasFilter(rest);
            case "pytest" -> !plain.isEmpty() || rest.contains("-k");
            case "go" -> !plain.isEmpty() && plain.get(0).equals("test") && rest.contains("-run");
            case "node" -> rest.contains("--test") && !plain.isEmpty();
            case "java" -> rest.contains("-runTests") && rest.stream().anyMatch(word -> word.startsWith("-Djawata.test.classlist="));
            default -> false;
        };
    }

    static int programAt(List<String> words) {
        int at = 0;
        while (at < words.size() && (words.get(at).matches("[A-Za-z_][A-Za-z0-9_]*=.*") || WRAPPERS.contains(name(words.get(at)))
                || words.get(at).startsWith("-") || words.get(at).matches("\\d+[smhd]?"))) {
            boolean locks = name(words.get(at)).equals("flock");
            at++;
            if (locks) {
                // flock [options] <the file it locks> <the command>: the file is no program (2e W14)
                while (at < words.size() && words.get(at).startsWith("-")) {
                    at++;
                }
                at++;
            }
        }
        return at;
    }

    /** A shell runs what follows {@code -c} as a line of its own, or else the script it is given. 
     * @param judge judges each command line the shell runs */
    private static boolean shellRuns(List<String> rest, Predicate<List<String>> judge) {
        for (int i = 0; i + 1 < rest.size(); i++) {
            if (rest.get(i).matches("(?i)-[a-z]*c|/c|-command")) {
                return Shell.commands(String.join(" ", rest.subList(i + 1, rest.size()))).stream().anyMatch(judge);
            }
        }
        List<String> script = new ArrayList<>(rest);
        while (!script.isEmpty() && script.get(0).startsWith("-")) {
            script.remove(0);
        }
        return !script.isEmpty() && judge.test(script);
    }

    /** Whether {@code cargo test} is given the name of a test, which is a word after it that is no option and no option's value. */
    private static boolean hasFilter(List<String> rest) {
        boolean afterTest = false;
        for (int i = 0; i < rest.size(); i++) {
            String word = rest.get(i);
            if (word.equals("test")) {
                afterTest = true;
            } else if (List.of("-p", "--package", "--manifest-path", "--features", "--target", "--bin", "--test", "-j").contains(word)) {
                i++;
            } else if (afterTest && !word.startsWith("-")) {
                return true;
            }
        }
        return false;
    }

    static String name(String word) {
        return word.substring(Math.max(word.lastIndexOf('/'), word.lastIndexOf('\\')) + 1);
    }

    /** Whether the command line runs any test, a single one or more. */
    public static boolean runsTests(String command) {
        return Shell.commands(command).stream().anyMatch(words -> wider(words) || single(words));
    }

    /** The programs that build a project or run its tests whatever they are told to do (28h-bugfixes 2e W14). */
    private static final List<String> BUILD_TOOLS = List.of("mvn", "mvnw", "mvnd", "gradle", "gradlew", "cargo", "npm", "yarn", "pnpm", "pytest", "go");

    /**
     * Whether the command line builds or runs tests (28h-bugfixes 2e W14, D13 item 6): one of its commands starts a build tool, or runs tests
     * in any way this class knows. Such a command comes from the repository's table of commands ({@link CommandTable}); a line that only
     * reads, lists or uses git is not one. As everything here it reads what is written: a script it does not know by name is not judged.
     */
    public static boolean buildsOrRunsTests(String command) {
        return runsTests(command) || Shell.commands(command).stream().anyMatch(TestCommands::startsABuildTool);
    }

    private static boolean startsABuildTool(List<String> words) {
        int at = programAt(words);
        if (at >= words.size()) {
            return false;
        }
        String program = name(words.get(at));
        List<String> rest = words.subList(at + 1, words.size());
        if (program.startsWith("jawata-hook-guard")) {
            int split = rest.indexOf("--");
            return split >= 0 && startsABuildTool(rest.subList(split + 1, rest.size()));
        }
        if (List.of("bash", "sh", "zsh", "cmd", "cmd.exe", "powershell", "pwsh").contains(program)) {
            return shellRuns(rest, TestCommands::startsABuildTool);
        }
        return BUILD_TOOLS.contains(program);
    }
}
