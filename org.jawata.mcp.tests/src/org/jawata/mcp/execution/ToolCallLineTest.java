package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ToolCall#line appends the target of a call to the name it is shown under, and must not repeat a part of the target the name already
 * says; ToolUse#of spells a native read of Java with the same line.
 */
class ToolCallLineTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ToolCall call(String name, String argumentsJson) {
        try {
            return new ToolCall(name, JSON.readTree(argumentsJson));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            count++;
        }
        return count;
    }

    @Test
    @DisplayName("a shown name that already says the pattern does not say it again, and the path is still appended")
    void theShownPatternIsNotRepeated() {
        ToolCall grep = call("Grep", "{\"pattern\":\"foo\",\"path\":\"src\"}");
        String line = grep.line("Grep foo");
        assertAll(
            () -> assertEquals(1, occurrences(line, "foo"), "THE CLAIM: 'foo' appears once, not twice; line was: " + line),
            () -> assertTrue(line.contains("src"), "the path is still on the line; line was: " + line));
    }

    @Test
    @DisplayName("CONTROL: with the bare name shown, the pattern and the path are both on the line, foo before src")
    void controlBareNameShowsBothParts() {
        ToolCall grep = call("Grep", "{\"pattern\":\"foo\",\"path\":\"src\"}");
        String line = grep.line("Grep");
        assertAll(
            () -> assertEquals(1, occurrences(line, "foo"), "line was: " + line),
            () -> assertEquals(1, occurrences(line, "src"), "line was: " + line),
            () -> assertTrue(line.indexOf("foo") < line.indexOf("src"), "foo before src; line was: " + line));
    }

    @Test
    @DisplayName("a shown name that already says the whole file path is not given it again")
    void theShownPathIsNotRepeated() {
        ToolCall read = call("Read", "{\"file_path\":\"/x/A.java\"}");
        assertEquals("Read /x/A.java", read.line("Read /x/A.java"));
    }

    @Test
    @DisplayName("a call with no target keys gives exactly the shown name")
    void aCallWithoutTargetGivesTheShownName() {
        ToolCall todo = call("TodoWrite", "{\"todos\":[]}");
        assertEquals("TodoWrite", todo.line("TodoWrite"));
    }

    @Test
    @DisplayName("a line longer than 300 characters is cut at 300 characters plus the single character '…'")
    void aLongLineIsCutAt300() {
        String shown = "Run " + "a".repeat(400);
        ToolCall run = call("Run", "{}");
        assertEquals(shown.substring(0, 300) + "…", run.line(shown));
    }

    @Test
    @DisplayName("K12: a line of exactly 300 characters is not cut and carries no '…'")
    void aLineOfExactly300IsNotCut() {
        String shown = "Run " + "a".repeat(296);
        ToolCall run = call("Run", "{}");
        assertEquals(shown, run.line(shown));
    }

    @Test
    @DisplayName("K12: a call that arrives wrapped, as toolName with its arguments under args, shows the target its args name")
    void aWrappedCallShowsTheTargetOfItsArgs() {
        ToolCall wrapped = call("call_tool", "{\"toolName\":\"Grep\",\"pattern\":\"outer\",\"args\":{\"pattern\":\"inner\",\"path\":\"src\"}}");
        assertEquals("Grep inner src", wrapped.line("Grep"));
    }

    @Test
    @DisplayName("ToolUse.of spells a native Grep on Java with exactly the line the call gives when shown as Grep")
    void aNativeGrepOnJavaMatchesTheCallLine() {
        ToolCall grep = call("Grep", "{\"pattern\":\"foo\",\"glob\":\"*.java\"}");
        List<ToolUse.ShellOnJava> shell = ToolUse.of(List.of(grep), 1, bare -> false).shellOnJava();
        assertAll(
            () -> assertEquals(1, shell.size()),
            () -> assertEquals(grep.line("Grep"), shell.get(0).command()));
    }

    @Test
    @DisplayName("ToolUse.of spells a native Read of a Java file as 'Read' and its file path, once")
    void aNativeReadOfJavaIsSpelledOnce() {
        ToolCall read = call("Read", "{\"file_path\":\"/x/A.java\"}");
        List<ToolUse.ShellOnJava> shell = ToolUse.of(List.of(read), 1, bare -> false).shellOnJava();
        assertEquals("Read /x/A.java", shell.get(0).command());
    }
}
