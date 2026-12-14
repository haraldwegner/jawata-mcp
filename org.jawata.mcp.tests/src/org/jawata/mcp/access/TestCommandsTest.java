package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28h z31: which command lines run more than a single test. */
class TestCommandsTest {

    @Test
    @DisplayName("28h z31: a build with its tests, a suite script and an unfiltered test command run more than a single test")
    void widerRunsAreRecognised() {
        List<String> missed = new ArrayList<>();
        for (String command : List.of("mvn test", "./mvnw -o -q -f build/pom.xml clean install", "cd app && mvn verify", "timeout 600 mvn -B package",
                "bash build/run-suite.sh 4 --full", "build/release-gate.sh", "./gradlew test", "gradle build", "cargo test --offline", "npm test",
                "npm run test", "pytest", "go test ./...", "node --test", "java -jar jawata.jar -runTests", "bash -c 'mvn test'",
                "/x/jawata-hook-guard bracket --cd /r --out /o -- mvn test", "echo start; cargo test")) {
            if (!TestCommands.runsMoreThanOneTest(command)) {
                missed.add(command);
            }
        }
        assertEquals(List.of(), missed);
    }

    @Test
    @DisplayName("28h z31: a single test, a build that skips the tests and a command that only mentions a test run do not")
    void singleRunsAndOtherCommandsPass() {
        List<String> refused = new ArrayList<>();
        for (String command : List.of("mvn -Dtest=FooTest test", "mvn clean package -DskipTests", "mvn -B compile", "./gradlew test --tests FooTest",
                "cargo test --offline the_one_test", "cargo build", "npm run build", "pytest tests/test_one.py", "go test ./pkg -run TestOne",
                "node --test test/one.test.mjs", "java -Djawata.test.classlist=/tmp/x -jar jawata.jar -runTests", "echo mvn test",
                "git commit -m 'mvn test passes'", "ls build/run-suite.sh.bak")) {
            if (TestCommands.runsMoreThanOneTest(command)) {
                refused.add(command);
            }
        }
        assertEquals(List.of(), refused);
    }

    @Test
    @DisplayName("28h z209: a single test, a wider run or a shell that runs tests counts as a test run")
    void runsTestsAcceptsASingleTestAndAWiderRun() {
        List<String> missed = new ArrayList<>();
        for (String command : List.of("mvn -Dtest=FooTest test", "./mvnw -q -Dtest=FooTest#bar verify", "mvn test", "./gradlew test --tests FooTest",
                "gradle test", "cargo test my_test", "pytest tests/test_a.py", "pytest -k bar", "go test -run TestX ./...",
                "bash -c \"mvn -Dtest=FooTest test\"", "timeout 600 mvn -Dtest=FooTest test",
                "node --test a.test.js", "java -runTests -Djawata.test.classlist=FooTest", "go test -run TestX", "pytest", "pytest -k",
                "mvn -Dit.test=FooIT verify", "mvnd -Dtest=FooTest test", "gradle test --tests FooTest",
                "sh -c \"mvn -Dtest=FooTest test\"", "zsh -c \"mvn -Dtest=FooTest test\"", "cmd /c \"mvn -Dtest=FooTest test\"",
                "cmd.exe /c \"mvn -Dtest=FooTest test\"", "powershell -command \"mvn -Dtest=FooTest test\"", "pwsh -c \"mvn -Dtest=FooTest test\"")) {
            if (!TestCommands.runsTests(command)) {
                missed.add(command);
            }
        }
        assertEquals(List.of(), missed);
    }

    @Test
    @DisplayName("28h z209: a build that skips the tests, a command that only mentions a test run and a listing run no test")
    void runsTestsRefusesWhatRunsNoTest() {
        List<String> accepted = new ArrayList<>();
        for (String command : List.of("ls -la", "echo mvn test", "git status", "mvn compile", "mvn -DskipTests package",
                "mvn -Dtest=FooTest -DskipTests test", "gradle build -x test", "cat pom.xml",
                "env FOO=1", "nice", "bash -c \"ls -la\"", "bash build.sh", "sh -c \"ls -la\"", "zsh -c \"ls -la\"", "cmd /c \"dir\"",
                "cmd.exe /c \"dir\"", "powershell -command \"ls -la\"", "pwsh -c \"ls -la\"", "mvn -Dtest=FooTest clean",
                "gradle help --tests FooTest", "cargo build my_test", "go build ./...", "node a.js", "java -jar jawata.jar")) {
            if (TestCommands.runsTests(command)) {
                accepted.add(command);
            }
        }
        assertEquals(List.of(), accepted);
    }

    @Test
    @DisplayName("28h z209: runsMoreThanOneTest stays false for a single test and true for a run of the whole suite")
    void runsMoreThanOneTestStaysFalseForASingleTest() {
        assertEquals(false, TestCommands.runsMoreThanOneTest("mvn -Dtest=FooTest test"));
        assertEquals(true, TestCommands.runsMoreThanOneTest("mvn test"));
    }

    @Test
    @DisplayName("2e W14: a command that starts a build tool builds or runs tests, also a build that skips the tests, also inside a shell; a listing, git and a script not known by name do not")
    void aCommandThatStartsABuildToolBuildsOrRunsTests() {
        List<String> missed = new ArrayList<>();
        for (String command : List.of("mvn -q -f build/pom.xml clean package -DskipTests", "./mvnw compile", "cargo build -p jawata-hook",
                "cargo test --lib hire", "npm run build", "npm ci", "bash -c \"cargo check\"", "flock /tmp/x.lock ./mvnw -q package -DskipTests",
                "node --test test/shape.test.mjs", "gradle assemble")) {
            if (!TestCommands.buildsOrRunsTests(command)) {
                missed.add(command);
            }
        }
        List<String> wronglyTaken = new ArrayList<>();
        for (String command : List.of("ls -la", "git status", "cat pom.xml", "echo mvn test", "bash build/run-class.sh org.x.FooTest", "tail -n 5 out.txt")) {
            if (TestCommands.buildsOrRunsTests(command)) {
                wronglyTaken.add(command);
            }
        }
        assertEquals(List.of(), missed, "a build or test command was not read as one");
        assertEquals(List.of(), wronglyTaken, "a command that builds nothing and runs no test was read as one that does");
    }

    @Test
    @DisplayName("2e W13: a command behind the tables' Node wrapper is read as the command it runs, so a test run through it is still a test run")
    void aCommandBehindTheNodeWrapperIsReadAsTheCommandItRuns() {
        assertEquals(true, TestCommands.runsTests("bash build/with-node.sh npm test --workspace packages/chat-core"));
        assertEquals(true, TestCommands.runsMoreThanOneTest("bash build/with-node.sh npm test"));
        assertEquals(true, TestCommands.runsTests("bash build/with-node.sh node --test packages/acp-contract/test/shape.test.mjs"));
        assertEquals(false, TestCommands.runsTests("bash build/with-node.sh npm run typecheck"), "CONTROL: a type check is no test run");
    }
}
