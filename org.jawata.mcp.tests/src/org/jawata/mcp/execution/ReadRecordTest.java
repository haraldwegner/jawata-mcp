package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.execution.ReadRecord.Kind;
import org.jawata.mcp.execution.ReadRecord.Read;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2e W19 (D13 item 9): what was read is recorded by the engine per hire, by kind and by item, with each arrival's kind. The
 * record by itself: how an answered call is read as a kind of read, and what a hire's record and the list of items read by more than one
 * agent say.
 */
class ReadRecordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode asked(String json) {
        try {
            return JSON.readTree(json);
        } catch (java.io.IOException unreadable) {
            throw new java.io.UncheckedIOException(unreadable);
        }
    }

    private static ToolResponse fileAnswered(String path, boolean inPart) {
        return ToolResponse.success(Map.of("path", path, "content", "0123456789", "totalLines", 10, "firstLine", 0, "truncated", inPart));
    }

    private static Optional<Kind> kindOf(String tool, String arguments, ToolResponse answer, boolean readsCode) {
        return ReadRecord.readOf(tool, asked(arguments), answer, readsCode).map(Read::kind);
    }

    @Test
    @DisplayName("2e W19: one call of each kind is read as its kind: a document whole and by section, a code file whole and by lines, a type's source whole and one member's, and a compiler tool's answer")
    void aCallOfEachKindIsReadAsItsKind() {
        ToolResponse source = ToolResponse.success(Map.of("source", "class Foo { }"));
        ToolResponse members = ToolResponse.success(Map.of("methods", List.of("a", "b")));
        Read plan = ReadRecord.readOf("files", asked("{\"action\":\"read\",\"path\":\"/p/plan.md\"}"), fileAnswered("/p/plan.md", false), false).orElseThrow();
        Read search = ReadRecord.readOf("search_symbols", asked("{\"query\":\"*Foo*\"}"), members, true).orElseThrow();

        assertAll(
            () -> assertEquals(new Read(Kind.DOCUMENT_WHOLE, "/p/plan.md", JSON.valueToTree(fileAnswered("/p/plan.md", false).getData()).toString().length()), plan,
                "a document read whole: its kind, the path as its item, and the size of the answer"),
            () -> assertEquals(Optional.of(Kind.DOCUMENT_SECTION), kindOf("files", "{\"action\":\"read\",\"path\":\"/p/plan.md\",\"offset\":3,\"limit\":2}", fileAnswered("/p/plan.md", true), false)),
            () -> assertEquals(Optional.of(Kind.WHOLE_FILE), kindOf("files", "{\"action\":\"read\",\"path\":\"/p/build.gradle\"}", fileAnswered("/p/build.gradle", false), false)),
            () -> assertEquals(Optional.of(Kind.LINE_RANGE), kindOf("files", "{\"action\":\"read\",\"path\":\"/p/Foo.java\",\"offset\":0,\"limit\":5}", fileAnswered("/p/Foo.java", true), false)),
            () -> assertEquals(Optional.of(new Read(Kind.WHOLE_FILE, "com.x.Foo", JSON.valueToTree(source.getData()).toString().length())),
                ReadRecord.readOf("inspect", asked("{\"kind\":\"source\",\"typeName\":\"com.x.Foo\"}"), source, true), "a type's whole source is a whole-file read of that type"),
            () -> assertEquals(Optional.of(Kind.LINE_RANGE), kindOf("inspect", "{\"kind\":\"source\",\"typeName\":\"com.x.Foo#bar\"}", source, true), "one member's source"),
            () -> assertEquals(Optional.of(Kind.COMPILER_ANSWER), kindOf("inspect", "{\"kind\":\"source\",\"typeName\":\"com.x.Big\"}", members, true),
                "a type too large to give whole is answered with its members, which is a compiler answer and no source"),
            () -> assertEquals(Kind.COMPILER_ANSWER, search.kind()),
            () -> assertEquals("search_symbols {\"query\":\"*Foo*\"}", search.item(), "a compiler answer's item is its call, so the same question asked twice is seen"));
    }

    @Test
    @DisplayName("2e W19: a call that read nothing is no read: a failed call, a write or a search of the files tool, and a tool that is no reader of code")
    void aCallThatReadNothingIsNoRead() {
        assertAll(
            () -> assertTrue(ReadRecord.readOf("files", asked("{\"action\":\"read\",\"path\":\"/p/gone.md\"}"), ToolResponse.invalidParameter("path", "no such file"), false).isEmpty(), "a failed read"),
            () -> assertTrue(kindOf("files", "{\"action\":\"write\",\"path\":\"/p/plan.md\"}", ToolResponse.success(Map.of("path", "/p/plan.md")), false).isEmpty(), "a write"),
            () -> assertTrue(kindOf("files", "{\"action\":\"search\",\"folder\":\"/p\"}", ToolResponse.success(Map.of("matches", List.of())), false).isEmpty(), "a search"),
            () -> assertTrue(kindOf("experience", "{\"kind\":\"recall\"}", ToolResponse.success(Map.of("rows", List.of())), false).isEmpty(), "a tool that reads no code"),
            () -> assertTrue(ReadRecord.readOf("inspect", null, null, true).isEmpty(), "a call with no answer"));
    }

    private static ReadRecord oneHireWithTwoArrivals() {
        ReadRecord record = new ReadRecord();
        record.record("plan-a", new Read(Kind.DOCUMENT_WHOLE, "/p/plan.md", 1000));
        record.record("plan-a", new Read(Kind.DOCUMENT_WHOLE, "/p/plan.md", 1000));
        record.record("plan-a", new Read(Kind.LINE_RANGE, "/p/Foo.java", 200));
        record.instructed("plan-a");
        record.record("plan-a", new Read(Kind.COMPILER_ANSWER, "inspect {}", 50));
        record.record("plan-a", new Read(Kind.WHOLE_FILE, "/p/Bar.java", -1));
        return record;
    }

    @Test
    @DisplayName("2e W19: a hire's record says the totals, the totals per kind, each arrival with its kind and what was read in it, and the items it read more than once; a read whose answer the engine did not see is counted and adds no size")
    void aHiresRecordSaysWhatItReadByKindByArrivalAndWhatItReadTwice() {
        Map<String, Object> read = oneHireWithTwoArrivals().of("plan-a", ReadRecord.NEW_TASK);
        Map<String, Object> nothing = new ReadRecord().of("plan-nobody", ReadRecord.FIRST);

        assertAll(
            () -> assertEquals(5, read.get("reads")),
            () -> assertEquals(2250L, read.get("chars")),
            () -> assertEquals(1, read.get("sizeNotSeen"), "the read with the program's own reader is counted as one whose size was not seen"),
            () -> assertEquals("{wholeFile={reads=1, chars=0, sizeNotSeen=1}, lineRange={reads=1, chars=200}, compilerAnswer={reads=1, chars=50}, documentWhole={reads=2, chars=2000}}",
                String.valueOf(read.get("byKind")), "the totals per kind, each kind that was read and no other"),
            () -> assertEquals("[{kind=new task, reads=3, chars=2200}, {kind=correction, reads=1, chars=50}]", String.valueOf(read.get("arrivals")),
                "the start as the kind it was started as, and what was read after an instruction as a correction; a read the engine did not"
                    + " answer is under no arrival, since when it was read is not known"),
            () -> assertEquals("[{item=/p/plan.md, kinds=[documentWhole], reads=2, chars=2000}]", String.valueOf(read.get("readMoreThanOnce")), "the item read twice"),
            () -> assertEquals(0, nothing.get("reads"), "a hire that read nothing through the engine"),
            () -> assertEquals("[{kind=first, reads=0, chars=0}]", String.valueOf(nothing.get("arrivals")), "has its one arrival and no read"));
    }

    @Test
    @DisplayName("2e W19: the items more than one agent of a plan read are listed with who read them, how often and how much in all; an item one agent read twice is not such an item")
    void theItemsMoreThanOneAgentReadAreListed() {
        ReadRecord record = oneHireWithTwoArrivals();
        record.record("plan-b", new Read(Kind.DOCUMENT_SECTION, "/p/plan.md", 300));
        record.record("plan-b", new Read(Kind.LINE_RANGE, "/p/Only.java", 10));
        Map<String, String> both = new LinkedHashMap<>();
        both.put("plan-a", "Ada · developer");
        both.put("plan-b", "Bo · developer");

        assertAll(
            () -> assertEquals("[{item=/p/plan.md, kinds=[documentWhole, documentSection], readBy=[Ada · developer, Bo · developer], reads=3, chars=2300}]",
                String.valueOf(record.byMoreThanOne(both))),
            () -> assertEquals(List.of(), record.byMoreThanOne(Map.of("plan-a", "Ada · developer")), "CONTROL: what one agent read twice was listed as read by more than one"));
    }

    @Test
    @DisplayName("2e W19: beyond the number of items kept by name a read is still counted in every total, and the record says how many reads it does not name")
    void aReadBeyondTheItemsKeptIsStillCounted() {
        ReadRecord record = new ReadRecord();
        for (int at = 0; at < ReadRecord.ITEMS_PER_HIRE + 3; at++) {
            record.record("plan-many", new Read(Kind.LINE_RANGE, "/p/File" + at + ".java", 10));
        }
        Map<String, Object> read = record.of("plan-many", ReadRecord.FIRST);

        assertAll(
            () -> assertEquals(ReadRecord.ITEMS_PER_HIRE + 3, read.get("reads"), "the total is cut at the number of items kept"),
            () -> assertEquals(3, read.get("readsOfItemsNotNamed"), "the record does not say how many reads it does not name"));
    }

    @Test
    @DisplayName("2e W19: a read with the program's own reader is read from its call: the file, whole or by lines, with no size; a search and a call of the engine's own tool are not such a read")
    void aReadWithTheProgramsOwnReaderIsReadFromItsCall() {
        assertAll(
            () -> assertEquals(Optional.of(new Read(Kind.WHOLE_FILE, "/p/Foo.java", -1)), ReadRecord.ownRead(new ToolCall("Read", asked("{\"file_path\":\"/p/Foo.java\"}")))),
            () -> assertEquals(Optional.of(new Read(Kind.LINE_RANGE, "/p/Foo.java", -1)),
                ReadRecord.ownRead(new ToolCall("Read", asked("{\"file_path\":\"/p/Foo.java\",\"offset\":10,\"limit\":20}")))),
            () -> assertEquals(Optional.of(new Read(Kind.DOCUMENT_WHOLE, "/p/notes.md", -1)), ReadRecord.ownRead(new ToolCall("read_file", asked("{\"path\":\"/p/notes.md\"}")))),
            () -> assertTrue(ReadRecord.ownRead(new ToolCall("Grep", asked("{\"path\":\"/p/Foo.java\",\"pattern\":\"x\"}"))).isEmpty(), "a search"),
            () -> assertTrue(ReadRecord.ownRead(new ToolCall("mcp__jawata__files", asked("{\"action\":\"read\",\"path\":\"/p/notes.md\"}"))).isEmpty(),
                "a call of the engine's tool, which the engine records as it answers"));
    }
}
