package org.jawata.mcp.models;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.spi.lang.AmbiguousTypeName;

/**
 * Standard response wrapper for all tool operations.
 * Provides consistent structure with success/error status, data, and metadata.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ToolResponse {

    private boolean success;
    private Object data;
    private ErrorInfo error;
    private ResponseMeta meta;

    private ToolResponse() {
        // Use factory methods
    }

    public boolean isSuccess() {
        return success;
    }

    public Object getData() {
        return data;
    }

    public ErrorInfo getError() {
        return error;
    }

    public ResponseMeta getMeta() {
        return meta;
    }

    /**
     * THE SAME REFUSAL, NOW NAMING THE SMALLER STEP IT LEAVES THE CALLER (S8b step 7, D3a).
     *
     * <p>Composes with every existing factory rather than duplicating them: a refusal site
     * keeps whatever it already builds — parameter, sentence, reason code — and appends this.
     * Adding a next-step argument to each factory instead would have widened four signatures
     * and left the sites that do not point anywhere carrying a null.</p>
     *
     * <p>A no-op on a success, on a response with no error, and where there is no step —
     * because "this refusal leaves you nothing smaller" is a real answer and the wire says it
     * by omission, exactly as {@link ErrorInfo#getReason()} does.</p>
     */
    public ToolResponse withNextStep(NextStep step) {
        if (success || error == null || step == null) {
            return this;
        }
        this.error = error.withNextStep(step);
        return this;
    }

    /**
     * Sprint 22 (POST layer): central steering injection. On a successful
     * response, attach the directional next-step nudge unless the tool already
     * set one. No-op on errors or when {@code steering} is null.
     */
    public void applySteering(String steering) {
        if (!success || steering == null) {
            return;
        }
        if (meta == null) {
            meta = ResponseMeta.builder().steering(steering).build();
        } else if (meta.getSteering() == null) {
            meta.setSteering(steering);
        }
    }

    /**
     * THE DEGRADATION STAMP (jawata-mcp#12) — a one-line notice that this resident is in
     * a degraded state, carried on EVERY response until the state is cured.
     *
     * <p><b>It applies to refusals as well as successes, and that is the whole point of
     * having a separate method rather than reusing {@link #applySteering}.</b> Steering
     * is advice about the next step and is meaningless on a refusal, so it no-ops there.
     * A degradation notice is the opposite: a refusal issued while the workspace is half
     * loaded is exactly the answer a caller is most likely to MISREAD as a fact about
     * their code, and the notice is what tells them it is a fact about the resident.</p>
     *
     * <p>Prepended rather than appended, so it is the first thing in the block a caller
     * reads. No-op when {@code notice} is null, which is what
     * {@code ResidentDegradation.stamp()} returns when nothing is degraded — an empty
     * {@code DEGRADED:} line would make "nothing is wrong" and "we did not check" render
     * identically.</p>
     */
    public void stampDegradation(String notice) {
        if (notice == null || notice.isBlank()) {
            return;
        }
        if (meta == null) {
            meta = ResponseMeta.builder().steering(notice).build();
            return;
        }
        String current = meta.getSteering();
        meta.setSteering(current == null || current.isBlank()
            ? notice : notice + "\n" + current);
    }

    /**
     * APPEND WHAT THE STORE KNOWS — Sprint 28g D42 — <b>on a refusal as well as a success.</b>
     *
     * <p>A separate method rather than a flag on {@link #appendSteering}, for the reason
     * {@link #stampDegradation} is separate: the no-op on failure is CORRECT for steering,
     * because steering is advice about the next step and a refused call has no next step to
     * advise. A flag would let any of that method's call sites opt out of the no-op without
     * saying why, which is how the distinction would be lost.</p>
     *
     * <p><b>What this carries is not advice, it is a fact about prior work on the target</b> —
     * what the store already knows about it, or that the store could not be read. On a REFUSAL
     * that fact is more relevant rather than less: a caller whose tool just declined is the
     * caller most likely to go and do the thing by hand, which is the duplicate D42 exists to
     * prevent. Riding {@code appendSteering} it was silent on exactly those answers — the
     * defect {@code mcp#12} records for the degradation notice, at the site that found it.</p>
     *
     * <p>Appended rather than prepended, unlike the degradation stamp: a degraded resident is
     * the frame a caller must read first, while prior work sits beside the answer.</p>
     */
    public void appendStoreAnswer(String block) {
        if (block == null || block.isBlank()) {
            return;
        }
        if (meta == null) {
            meta = ResponseMeta.builder().steering(block).build();
            return;
        }
        String current = meta.getSteering();
        meta.setSteering(current == null || current.isBlank()
            ? block : current + "\n" + block);
    }

    /**
     * Sprint 26: APPEND a steering block — composes with (never replaces) the
     * tool's own steering line. Used by the watch engine and the server-side
     * checks; no-op on errors and blank blocks.
     */
    public void appendSteering(String block) {
        if (!success || block == null || block.isBlank()) {
            return;
        }
        if (meta == null) {
            meta = ResponseMeta.builder().steering(block).build();
            return;
        }
        String current = meta.getSteering();
        meta.setSteering(current == null || current.isBlank()
            ? block : current + "\n" + block);
    }

    /**
     * Create a successful response with data and optional metadata.
     */
    public static ToolResponse success(Object data) {
        return success(data, null);
    }

    /**
     * Create a successful response with data and metadata.
     */
    public static ToolResponse success(Object data, ResponseMeta meta) {
        ToolResponse response = new ToolResponse();
        response.success = true;
        response.data = data;
        response.meta = meta;
        return response;
    }

    /**
     * Create an error response with error info.
     */
    public static ToolResponse error(ErrorInfo error) {
        ToolResponse response = new ToolResponse();
        response.success = false;
        response.error = error;
        return response;
    }

    /**
     * Create an error response with code, message, and optional hint.
     */
    public static ToolResponse error(String code, String message, String hint) {
        return error(new ErrorInfo(code, message, hint));
    }

    /**
     * An error that carries the DIAGNOSIS, not just the verdict.
     *
     * <p>A bare error code moves the mystery up one level: the caller now knows something is
     * wrong and still has to go and find out what. When a refusal is caused by something in
     * the USER's world — a broken project, a missing directory — the response must say which
     * one, what is wrong with it, and what to do about it, so it can be fixed at a glance
     * rather than investigated.</p>
     */
    public static ToolResponse error(String code, String message, String hint, Object data) {
        ToolResponse response = error(new ErrorInfo(code, message, hint));
        response.data = data;
        return response;
    }

    /**
     * Create a project not loaded error.
     */
    public static ToolResponse projectNotLoaded() {
        return error(ErrorInfo.projectNotLoaded());
    }

    /**
     * The host owns the workspace, so {@code verb} (load_project, project add, project remove) does not apply.
     */
    public static ToolResponse hostOwnsWorkspace(String verb) {
        return error(ErrorInfo.hostOwnsWorkspace(verb));
    }

    /**
     * Create a project loading in progress response.
     * Used when auto-load is still running asynchronously.
     */
    public static ToolResponse projectLoading() {
        return error("PROJECT_LOADING",
            "Project is loading, please wait...",
            "The project is being loaded asynchronously. Call health_check to monitor loading status.");
    }

    /**
     * Create a project load failed error.
     */
    public static ToolResponse projectLoadFailed(String errorMessage) {
        return error("PROJECT_LOAD_FAILED",
            "Project failed to load: " + errorMessage,
            "Check the project path and ensure it's a valid Java project.");
    }

    /**
     * Create a symbol not found error.
     *
     * <p>Sprint 28a (D11): the hint names WHICH workspace looked and failed. A bare
     * "not found" from one of several jawata servers reads as "does not exist",
     * when the truth is "does not exist HERE" — the enriched hint sends the agent
     * to its other workspace servers instead of to a wrong conclusion.</p>
     */
    public static ToolResponse symbolNotFound(String message) {
        return symbolNotFound(message, null);
    }

    /**
     * The same not-found, told WHICH name failed to resolve (mcp#27 stage 1).
     *
     * <p>THE PARAMETER OF THE ONE-ARGUMENT FORM IS A MESSAGE, NOT A SYMBOL, and every one of
     * its production callers passes prose — {@code "No symbol found at position"},
     * {@code "'com.foo.Bar' not found in workspace scope … it is gone, not moved."}. That is
     * why the sibling peek could not simply be hung off it: it was handed a sentence and had
     * nothing to ask another resident about. Measured live against two residents, not
     * reviewed — a unit test that calls the one-argument form with an FQN passes while every
     * real caller falls back.</p>
     *
     * <p>So a caller that HOLDS the resolved name passes it here as well, and only then can
     * the miss become "not here — workspace X has it". A caller that has only a message keeps
     * the one-argument form and gets the naming-only hint, which is the honest answer when
     * there is nothing to ask about.</p>
     *
     * @param message what the human reads — unchanged, and still the error's message
     * @param symbol  the name that failed to resolve, or null when the caller has none
     */
    public static ToolResponse symbolNotFound(String message, String symbol) {
        ErrorInfo base = ErrorInfo.symbolNotFound(message);
        String elsewhere = symbol == null
            ? WorkspaceIdentity.elsewhereHint()
            : WorkspaceIdentity.elsewhereHint(symbol);
        if (elsewhere == null) {
            return error(base);
        }
        return error(new ErrorInfo(base.getCode(), base.getMessage(),
            joinHints(base.getHint(), elsewhere)));
    }

    /**
     * Join two hint sentences so the reader sees two sentences (mcp#32).
     *
     * <p>Concatenating with a bare space produced
     * "…find available symbols This is the 'x' workspace…" — one run-on line in
     * every not-found answer. A hint that already ends in punctuation is left
     * alone.</p>
     */
    private static String joinHints(String base, String addition) {
        if (base == null || base.isBlank()) {
            return addition;
        }
        String trimmed = base.stripTrailing();
        boolean ended = trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?")
            || trimmed.endsWith(":") || trimmed.endsWith(";");
        return trimmed + (ended ? " " : ". ") + addition;
    }

    /**
     * Create an invalid coordinates error.
     */
    public static ToolResponse invalidCoordinates(int line, int column, String reason) {
        return error(ErrorInfo.invalidCoordinates(line, column, reason));
    }

    /**
     * Create an invalid parameter error.
     */
    public static ToolResponse invalidParameter(String param, String reason) {
        return error(ErrorInfo.invalidParameter(param, reason));
    }

    /**
     * The same, naming WHICH precondition declined so a caller need not read the prose —
     * see {@link ErrorInfo} for the defect that motivated it.
     */
    public static ToolResponse invalidParameter(String param, String reason, String reasonCode) {
        return error(ErrorInfo.invalidParameter(param, reason, reasonCode));
    }

    /**
     * The arguments were valid and resolved; the operation does not apply to the code they
     * name — see {@link ErrorInfo#PRECONDITION_NOT_MET}. Use this rather than
     * {@code invalidParameter} whenever the caller's inputs were fine.
     */
    public static ToolResponse preconditionNotMet(String reason, String reasonCode) {
        return error(ErrorInfo.preconditionNotMet(reason, reasonCode));
    }

    /** The same, naming the smaller step or sibling operation that DOES apply. */
    public static ToolResponse preconditionNotMet(String reason, String reasonCode,
                                                  NextStep nextStep) {
        return error(ErrorInfo.preconditionNotMet(reason, reasonCode, nextStep));
    }

    /**
     * bugs.md #11 (Sprint 14): create a PROJECT_KEY_DROPPED error for a key
     * that was valid earlier in the session but has since been unloaded.
     */
    public static ToolResponse projectKeyDropped(String projectKey, long droppedAtMillis) {
        return error(ErrorInfo.projectKeyDropped(projectKey, droppedAtMillis));
    }

    /**
     * Create a security violation error.
     */
    public static ToolResponse securityViolation(String reason) {
        return error(ErrorInfo.securityViolation(reason));
    }

    /**
     * Create an internal error response.
     */
    public static ToolResponse internalError(String message) {
        return error(ErrorInfo.internalError(message));
    }

    /**
     * Create an internal error response from an exception.
     *
     * <p>Carries the exception CLASS and top frame — "Internal error: null"
     * (an NPE's message) identifies nothing, and cost a live diagnosis
     * exactly that way (C13-c).</p>
     */
    public static ToolResponse internalError(Throwable e) {
        if (isCancellation(e)) {
            return error("OPERATION_CANCELLED", "The request was cancelled while it was being worked (" + e.getClass().getSimpleName()
                + "), so it has no answer; this is not a bug in the tool.", "Ask again.");
        }
        AmbiguousTypeName ambiguous = ambiguousTypeIn(e);
        if (ambiguous != null) {
            List<Map<String, Object>> candidates = new ArrayList<>();
            for (AmbiguousTypeName.Candidate candidate : ambiguous.candidates()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("projectKey", candidate.projectKey());
                entry.put("filePath", candidate.filePath());
                candidates.add(entry);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("typeName", ambiguous.typeName());
            data.put("candidates", candidates);
            return error(AmbiguousTypeName.CODE, ambiguous.getMessage(),
                "Pass projectKey with the one you mean (project(action=list) has the keys), or filePath of a file inside it.").withData(data);
        }
        return error(ErrorInfo.internalError(e.getClass().getSimpleName()
            + (e.getMessage() != null ? ": " + e.getMessage() : "")
            + (e.getStackTrace().length > 0 ? " at " + e.getStackTrace()[0] : "")));
    }

    /** The AmbiguousTypeName an exception is or carries in its cause chain (a wrapper hides it), or null; at most 20 links are followed. */
    private static AmbiguousTypeName ambiguousTypeIn(Throwable e) {
        Throwable current = e;
        for (int link = 0; current != null && link < 20; link++) {
            if (current instanceof AmbiguousTypeName ambiguous) {
                return ambiguous;
            }
            Throwable cause = current.getCause();
            if (cause == current) {
                return null;
            }
            current = cause;
        }
        return null;
    }

    /**
     * Whether an exception says the work was cancelled and not that it broke: an editor cancels a request it no longer wants by interrupting
     * the thread working it, and the Eclipse model then throws its cancellation (named by class here, because this package knows no Eclipse
     * type) out of whatever it was reading.
     */
    private static boolean isCancellation(Throwable e) {
        return e instanceof java.util.concurrent.CancellationException || "OperationCanceledException".equals(e.getClass().getSimpleName());
    }

    /**
     * THE SAME RESPONSE, CARRYING OTHER DATA.
     *
     * <p>A copy that equals this one in everything but its data: success, the error with its code, message, hint, reason and
     * next step, and the meta. It exists so a layer that adds a fact to an answer it did not build (a count every refusal of a
     * tool carries) need not rebuild the error by hand and lose what the refusal's own site set. This response is not changed.</p>
     *
     * @param given the data of the copy, possibly null
     */
    public ToolResponse withData(Object given) {
        ToolResponse copy = new ToolResponse();
        copy.success = success;
        copy.data = given;
        copy.error = error;
        copy.meta = meta;
        return copy;
    }

    /**
     * Sprint 28i (5.4-6): stamp what a read-only language tool searched onto this answer's meta, creating the meta when there is none.
     * A null or empty map sets nothing.
     */
    public ToolResponse withSearched(java.util.Map<String, Object> searched) {
        if (searched == null || searched.isEmpty()) {
            return this;
        }
        if (meta == null) {
            meta = ResponseMeta.builder().build();
        }
        meta.setSearched(searched);
        return this;
    }
}
