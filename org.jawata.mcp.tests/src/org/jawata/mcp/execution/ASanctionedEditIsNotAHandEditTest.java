package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A sanctioned Edit is an instruction that names {@code TOOL: Edit} on a file no engine tool can change (TypeScript, Rust, build files).
 * When the worker makes that one edit, its run is scored as written and the observer raises no hand-edit flag. Read through the entry the
 * observer uses, {@link Observer#observe}, which takes its flags from {@link Instructions#score}.
 */
class ASanctionedEditIsNotAHandEditTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** No bare name is a jawata tool here, so an Edit is the brain's own editor. */
    private static final Function<String, Optional<Boolean>> NO_ENGINE_TOOLS = bare -> Optional.empty();

    private static List<Instructions.Instruction> issuedEdit(String file, String before, String after) throws Exception {
        return List.of(new Instructions.Instruction(1, "Edit", edit(file, before, after)));
    }

    private static JsonNode edit(String file, String before, String after) throws Exception {
        return JSON.readTree("{\"file_path\":\"" + file + "\",\"old_string\":\"" + before + "\",\"new_string\":\"" + after + "\"}");
    }

    private static ToolCall editCall(String file, String before, String after) throws Exception {
        return new ToolCall("Edit", edit(file, before, after));
    }

    @Test
    void aSanctionedEditOfANonJavaFileRunsAsWrittenAndRaisesNoHandEditFlag() throws Exception {
        List<Instructions.Instruction> issued = issuedEdit("/p/app/bundle.ts", "version = 1", "version = 2");
        List<ToolCall> made = List.of(editCall("/p/app/bundle.ts", "version = 1", "version = 2"));
        Instructions.Score score = Instructions.score(issued, made, NO_ENGINE_TOOLS);
        Observer.Observation observed = Observer.observe(issued, made, NO_ENGINE_TOOLS, List.of(), null, false);
        assertAll(
            () -> assertEquals(1, score.ranAsWritten(), score.notAsWritten().toString()),
            () -> assertEquals(List.of(), score.extraCodeChangingCalls(), "the sanctioned edit is not a code-changing call no instruction asked for"),
            () -> assertEquals(List.of(), Observer.flags(score), "no hand-edit flag for the sanctioned edit"),
            () -> assertEquals(List.of(), observed.flagged(), "the observer raises no flag for a run that did what was asked"));
    }

    @Test
    void anEditOfAJavaFileNoInstructionAskedForIsFlaggedAsAHandEdit() throws Exception {
        List<Instructions.Instruction> issued = issuedEdit("/p/app/bundle.ts", "version = 1", "version = 2");
        List<ToolCall> made = List.of(
            editCall("/p/app/bundle.ts", "version = 1", "version = 2"),
            editCall("/p/src/Foo.java", "int a;", "int b;"));
        Instructions.Score score = Instructions.score(issued, made, NO_ENGINE_TOOLS);
        Observer.Observation observed = Observer.observe(issued, made, NO_ENGINE_TOOLS, List.of(), null, false);
        assertAll(
            () -> assertEquals(1, score.ranAsWritten(), "the instructed edit still ran as written"),
            () -> assertEquals(List.of("Edit"), score.extraCodeChangingCalls(), "the Java edit is the code-changing call no instruction asked for"),
            () -> assertTrue(observed.flagged().stream()
                    .anyMatch(f -> f.instruction() == 0 && f.why().equals("a code-changing call that no instruction asked for: Edit")),
                observed.flagged().toString()));
    }

    @Test
    void anEditOfTheSameFileWithOtherTextIsNotScoredAsRunAsWritten() throws Exception {
        List<Instructions.Instruction> issued = issuedEdit("/p/app/bundle.ts", "version = 1", "version = 2");
        List<ToolCall> made = List.of(editCall("/p/app/bundle.ts", "version = 1", "version = 3"));
        Instructions.Score score = Instructions.score(issued, made, NO_ENGINE_TOOLS);
        assertAll(
            () -> assertEquals(0, score.ranAsWritten(), "other new text is not the instructed edit"),
            () -> assertTrue(score.notAsWritten().contains("instruction 1: Edit was called, but not with the arguments written"),
                score.notAsWritten().toString()),
            () -> assertTrue(Observer.flags(score).stream().anyMatch(f -> f.instruction() == 1), "the deviation is flagged against instruction 1"));
    }

    @Test
    void theWorkersMeasureCountsASanctionedEditAsAChangeByHand() {
        RunEffects.Classification run = RunEffects.classify(List.of("Edit"), 0, NO_ENGINE_TOOLS, Optional.empty());
        assertEquals(1, run.changesByHand(), "RunEffects classifies by name, so a sanctioned Edit is a hand change there");
    }
}
