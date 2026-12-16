package org.jawata.mcp.execution;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * What one program's adapter says about how it speaks ACP (28h-bugfixes Stage 2d, C26-17). The session asks it by the brain id its program
 * carries and holds none of these rules itself. Every default is the neutral answer, which applies no program's rule; a program's adapter
 * overrides the ones it has.
 */
public interface AcpAdapter {

    /** The neutral adapter, which applies no program rule: what any brain id nobody knows is given. */
    AcpAdapter NEUTRAL = new AcpAdapter() {
    };

    /** The five programs' adapters, each the one its brain holds ({@link SeatHire.Brain#adapter}), in the order the brains are listed. */
    static java.util.List<AcpAdapter> known() {
        return SeatHire.Brain.programs().stream().map(SeatHire.Brain::adapter).toList();
    }

    /**
     * The tool of the resident a permission title names in the form of any program that has one, or null: for a reader that has a title and no
     * program, such as the card of a hire.
     */
    static String residentToolInAnyTitle(String title) {
        for (AcpAdapter known : known()) {
            String tool = known.residentToolIn(title);
            if (tool != null) {
                return tool;
            }
        }
        return null;
    }

    /** The tool of the resident a raw input names in the form of any program that has one, or null. */
    static String residentToolInAnyInput(JsonNode rawInput) {
        for (AcpAdapter known : known()) {
            String tool = known.residentToolOf(rawInput);
            if (tool != null) {
                return tool;
            }
        }
        return null;
    }

    /** The brain id this adapter speaks for; empty for the neutral adapter. */
    default String brain() {
        return "";
    }

    /** Adds to the parameters of {@code session/new} and {@code session/load} the options this program takes. */
    default void sessionOptions(ObjectNode params, AcpBrainSession.OwnTools ownTools) {
    }

    /**
     * Adds, after {@link #sessionOptions}, what the session of a HIRE is asked beyond a principal's (28h-bugfixes 2e W5, D13 item 3 (a)): a
     * hire takes its instructions from its role text and its brief, so the texts the program adds for a person at a keyboard are left out
     * of its context where the program can be asked to. The principal's own session is never given these.
     */
    default void hireOptions(ObjectNode params) {
    }

    /**
     * The switches of the program's own start that a HIRE's process is started with, for a program that takes no session option for what
     * {@link #hireOptions} asks (28h-bugfixes 2e W7, row 28hb-260). A switch is used only where the program's own help lists it
     * ({@link HireSwitches}), since a switch a version of the program does not know stops its start. The principal's process is never
     * started with these. None by default.
     */
    default java.util.List<String> hireSwitches() {
        return java.util.List.of();
    }

    /**
     * Adds, after {@link #sessionOptions}, what the session of the engine's ONE-WORD TEST of a model is asked (28h-bugfixes 2e W20c, row
     * 28hb-100): the test goes the way a hire goes, through the program's agent session, and is asked to carry as little as the program
     * allows, so that it costs about what a test on the program's command line cost. A program that takes no such option gets none, and its
     * test then carries what any session of it carries.
     *
     * @param params the parameters of {@code session/new}
     * @param prompt the one sentence the test sends, for a program whose own instructions can be replaced by it
     */
    default void modelTestOptions(ObjectNode params, String prompt) {
    }

    /**
     * The models the program says a turn ran on, read from the answer to {@code session/prompt} (28h-bugfixes 2e W20c): what the test of a
     * seat's model compares with the model the seat names. Empty for a program that names none, which a reader must not take for a match.
     *
     * @param answer the answer to the prompt, or null when the program gave none
     */
    default java.util.List<String> modelsOfTurn(JsonNode answer) {
        return java.util.List.of();
    }

    /**
     * The name this program gives a call it opens, read from the {@code tool_call} update.
     *
     * @param update the update
     * @param named  the name the session has for the call from its title
     * @return the name to keep, {@code named} when this program spells no other
     */
    default String openedCallName(JsonNode update, String named) {
        return named;
    }

    /** The call a later {@code tool_call_update} names, in the form this program names it there; none when it does not. */
    default Optional<ToolCall> callOfUpdate(JsonNode update) {
        return Optional.empty();
    }

    /** The call as the form every rule that reads a call's name reads, when this program spells it another way; the call itself otherwise. */
    default ToolCall callSpelledByProgram(ToolCall call) {
        return call;
    }

    /** Whether an update says the program began (true) or ended (false) compacting its context; none for any other update. */
    default Optional<Boolean> compactionIn(JsonNode update) {
        return Optional.empty();
    }

    /** The commands this program carries by itself, which the chat's list of commands offers while the program is main's; none by default. */
    default java.util.List<AdapterCommand> ownCommands() {
        return java.util.List.of();
    }

    /**
     * The name the program gives its own session, read from a {@code session_info_update} update (row 28hb-228); none when the update is
     * another one, carries no title, or this program sends none.
     */
    default Optional<String> sessionTitleIn(JsonNode update) {
        return Optional.empty();
    }

    /** The tool of the resident a permission title names in this program's form, or null. */
    default String residentToolIn(String title) {
        return null;
    }

    /** The tool of the resident a permission request's raw input names in this program's form, or null. */
    default String residentToolOf(JsonNode rawInput) {
        return null;
    }

    /**
     * What a hire's own settings are, as far as they decide how a program's writes are bounded.
     *
     * @param readOnly         whether the hire is asked to propose and not to write
     * @param residentAttached whether the resident's tools are attached to the hire
     * @param builtIns         the program's own read-only tools the hire is offered; empty for none
     * @param sandbox          the program's own sandbox mode the hire runs in; empty for none
     */
    record Writes(boolean readOnly, boolean residentAttached, java.util.List<String> builtIns, String sandbox) {
    }

    /**
     * What this program's settings are for a seat, as far as they decide how its writes are bounded: the one place a program's facts about a
     * seat's writes are kept. The neutral answer is the one of a program whose read-only mode is its plan mode, with no resident attached.
     *
     * @param editsFiles whether the seat may use its program's own file editors
     * @param planMode   whether the hire runs in its program's plan mode
     * @param readers    the program's own read-only tools the seat lists, in the order the program offers them
     * @return the settings of the seat on this program
     */
    default Writes writesOf(boolean editsFiles, boolean planMode, java.util.List<String> readers) {
        return new Writes(planMode, false, java.util.List.of(), "");
    }

    /** How this program's writes are bounded for a hire with these settings; the one place its sentence is kept. */
    default WriteContainment writeContainment(Writes writes) {
        return WriteContainment.none("this program's write bound is not known to the engine");
    }

    /**
     * Whether the program's own editors can be left out of its session by a session option. A program that cannot is left in its normal mode
     * (a read-only mode hides the engine's tools with them) and what it writes with its own editor is read from its stream afterwards.
     */
    default boolean canWithholdOwnEditors() {
        return false;
    }

    /**
     * Whether the program runs under jawata's hook guard, so that its tool calls are judged by the hook before the engine sees a request for
     * them. The neutral answer is false: a program the engine cannot show to be guarded is one whose resident shell calls the person is asked
     * about (FX-E4). Every program's adapter answers it explicitly, from where the studio installs the hook for that program.
     */
    default boolean carriesHookGuard() {
        return false;
    }

    /** The model value this program's command line takes for a display name a seat holds. */
    default String commandLineModel(String named) {
        return named;
    }

    /** The note a token usage report carries about whose figures it is. */
    default String usageNote() {
        return "acp: inputTokens counted without the cached parts, which are added; this adapter's figures not checked";
    }
}
