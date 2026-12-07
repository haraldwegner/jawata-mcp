package org.jawata.mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IType;
import org.eclipse.ltk.core.refactoring.Change;
import org.jawata.core.IJdtService;
import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.change.CheckedChange;
import org.jawata.mcp.change.DiffRenderer;
import org.jawata.mcp.change.DiffView;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.java.JavaChange;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.refactoring.JdtRefactoringEngine;
import org.jawata.mcp.refactoring.RecipeEngine;
import org.jawata.mcp.tools.data.ClassToRecordTool;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A refactoring that writes a new class and goes on to a RECORD where that class only carries values (28h z150).
 *
 * <p>JDT's engines write a class: Extract Class one with a setter per field, Introduce Parameter Object one with a constructor and
 * getters. Where the values never change, a record says so in the language, and JDT ships the conversion. The way there is more than
 * one change, though, and each is made on the files the one before wrote, so it is not one prepared change. This class holds what
 * the tools share: the changes are performed as one, compiled at the end, and taken back by one undo handle; where one of them
 * declines, all of it is taken back and the caller gets what the tool always gave, the class, with the reason in the answer.</p>
 *
 * <p>A subclass says two things. In {@link #prepareChange}, through {@link #writtenAsAClass}: what in the request itself already
 * speaks against a record. In {@link #toTheRecord}: the changes after its own.</p>
 *
 * <p>The answer says which was written under {@link #WRITTEN_AS}, and for a class why it is no record under
 * {@link #WHY_NOT_A_RECORD}. A staged request ({@code auto_apply=false}) is one change by its nature and stays the class.</p>
 */
public abstract class AbstractRecordEndingTool extends AbstractApplyingRefactoringTool {

    /** The answer's key for WHAT was written: {@code record} or {@code class}. */
    public static final String WRITTEN_AS = "writtenAs";

    /** The answer's key for WHY a class was written and no record. Absent exactly when a record was written. */
    public static final String WHY_NOT_A_RECORD = "whyNotARecord";

    /** Thrown by a step to say, in words for the caller, why it does not apply here. All that was performed is then taken back. */
    public static final class Declined extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public Declined(String why) {
            super(why);
        }
    }

    /**
     * The way from the prepared class to the record.
     *
     * @param steps       the changes after the tool's own, each built when its turn comes, on the files as they then are
     * @param summary     the one line that names the whole change
     * @param createdFile the name of the file the tool's own change creates, or null when it creates none; the answer's diff shows
     *                    that file from nothing, because the class the first change wrote into it is a state the caller never had
     * @param source      the file the tool's own change starts from; the model's copy of it is dropped before the class is
     *                    prepared a second time
     */
    public record ToTheRecord(List<RecipeEngine.Step> steps, String summary, String createdFile, ICompilationUnit source) {
    }

    /** How the try for a record ended: the answer when one was written, else the reason, with everything taken back. */
    private record Ending(ToolResponse response, String declined) {
    }

    private final JdtRefactoringEngine jdt = new JdtRefactoringEngine();

    /** Asked for JDT's conversion of the written class, the last step of every way to a record. */
    private final ClassToRecordTool toRecord;

    protected AbstractRecordEndingTool(Supplier<IJdtService> serviceSupplier, RefactoringChangeCache changeCache) {
        super(serviceSupplier, changeCache);
        this.toRecord = new ClassToRecordTool(serviceSupplier, changeCache);
    }

    /**
     * The changes after the tool's own. Called before anything is performed, with the request as {@link #prepareChange} saw it,
     * so whatever it looks up is looked up in the files as they were.
     */
    protected abstract ToTheRecord toTheRecord(IJdtService service, JsonNode arguments) throws Exception;

    /**
     * What a subclass's {@link #prepareChange} puts into the extras of its answer: its own change writes a class, and, when the
     * request itself already rules a record out, why ({@code null} when nothing in the request does).
     */
    protected static void writtenAsAClass(Map<String, Object> extras, String whyNotARecord) {
        extras.put(WRITTEN_AS, "class");
        if (whyNotARecord != null) {
            extras.put(WHY_NOT_A_RECORD, whyNotARecord);
        }
    }

    /** JDT's conversion of the written class to a record, as a step's change; {@link Declined} in JDT's words when it refuses. */
    protected final Change convertedToARecord(IType written) throws Exception {
        CheckedChange conversion = jdt.propose(toRecord.conversionOf(written, written.getCompilationUnit()),
            "convert " + written.getElementName() + " to a record");
        if (conversion.isRefused()) {
            throw new Declined("JDT's conversion to a record declined " + written.getElementName() + ": " + conversion.messages());
        }
        return conversion.change();
    }

    /** The type the tool's own change wrote, looked up when asked: in its own file beside {@code beside}, or nested in it. */
    protected static IType writtenType(IType beside, String name, boolean topLevel) {
        IType written = topLevel ? beside.getPackageFragment().getCompilationUnit(name + ".java").getType(name) : beside.getType(name);
        if (!written.exists()) {
            throw new IllegalStateException(name + " is not where the change before should have written it");
        }
        return written;
    }

    @Override
    protected final ToolResponse carryOut(IJdtService service, JsonNode arguments, boolean autoApply, Preparation theClass) {
        if (theClass.extras.containsKey(WHY_NOT_A_RECORD)) {
            return super.carryOut(service, arguments, autoApply, theClass);
        }
        if (!autoApply) {
            return super.carryOut(service, arguments, false, asAClassBecause(theClass, "auto_apply=false stages ONE change, and a record"
                + " takes more than one, each made on the files the one before wrote. Call again without auto_apply and it ends in a"
                + " record; one undo handle takes all of it back"));
        }
        try {
            ToTheRecord way = toTheRecord(service, arguments);
            Ending ending = asOne(service, arguments, theClass, way);
            if (ending.response() != null) {
                return ending.response();
            }
            // The first change was performed and taken back, and a change is performed once, so the class is prepared again. The
            // model's copy of the file is dropped first: it is refreshed only when the workspace reports the write, which can come
            // after the next read (the race RecipeEngine closes its units for).
            if (way.source() != null && way.source().isOpen() && !way.source().isWorkingCopy()) {
                way.source().close();
            }
            Preparation again = prepareChange(service, arguments);
            if (again.error != null) {
                return again.error;
            }
            return super.carryOut(service, arguments, true, asAClassBecause(again, ending.declined()));
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("{} on the way to a record failed: {}", getName(), e.toString(), e);
            return ToolResponse.internalError(e);
        }
    }

    /** The same prepared change, with an answer that says a class is written and why it is no record. */
    private static Preparation asAClassBecause(Preparation prepared, String whyNotARecord) {
        Map<String, Object> extras = new LinkedHashMap<>(prepared.extras);
        writtenAsAClass(extras, whyNotARecord);
        return Preparation.of(prepared.change, prepared.summary, extras, prepared.afterApply);
    }

    /** Performs the tool's own change and the steps after it as one. Whatever stops them is the reason returned, and nothing of them is left behind. */
    private Ending asOne(IJdtService service, JsonNode arguments, Preparation theClass, ToTheRecord way) throws Exception {
        ChangeContext context = JavaChange.contextFor(service);
        // Keyed by the file itself: the engine spells one file's path in more than one way (relative to the project, or absolute).
        Map<java.nio.file.Path, String> before = new LinkedHashMap<>();
        for (String path : ChangeEngine.affectedFilePaths(theClass.change, context)) {
            before.put(service.getPathUtils().resolve(path), textOf(service, path));
        }

        String[] declined = new String[1];
        List<RecipeEngine.Step> steps = new ArrayList<>();
        steps.add(() -> theClass.change);
        for (RecipeEngine.Step step : way.steps()) {
            steps.add(() -> {
                try {
                    return step.build();
                } catch (Declined why) {
                    declined[0] = why.getMessage();
                    throw why;
                }
            });
        }
        RecipeEngine.Result result = RecipeEngine.run(way.summary(), steps, service);
        if (!result.ok()) {
            return new Ending(null, declined[0] != null ? declined[0]
                : "a step on the way to the record failed and all of it was taken back (" + result.error() + ")");
        }
        if (!result.compileVerified()) {
            ChangeEngine.perform(result.compositeUndo(), context);
            return new Ending(null, "the record did not compile and was taken back: " + result.introducedErrors());
        }

        // The diff is from the files as they were before the FIRST change to the files as they are now. The file the first change
        // created is shown from nothing: the engine's own diff starts at the class that change wrote, which the caller never saw.
        List<DiffRenderer.FileDiff> diffs = new ArrayList<>();
        for (String path : result.modifiedFilePaths()) {
            java.nio.file.Path file = service.getPathUtils().resolve(path);
            String was = before.containsKey(file) ? before.get(file)
                : file.getFileName().toString().equals(way.createdFile()) ? "" : null;
            if (was == null) {
                // Not a file of this change. The engine's list also holds what a build wrote meanwhile, and a class file is no text.
                continue;
            }
            String now = textOf(service, path);
            if (!was.equals(now)) {
                diffs.add(new DiffRenderer.FileDiff(path, was, now));
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operation", getName());
        data.put("applied", true);
        data.put("filesModified", result.modifiedFilePaths());
        data.put("compileVerified", true);
        DiffView.of(DiffRenderer.unifiedDiff(diffs), DiffView.fullRequested(arguments)).putInto(data);
        data.put("undoChangeId", changeCache.put(RefactoringChangeCache.Kind.UNDO, result.compositeUndo(), "undo: " + way.summary(), "",
            result.modifiedFilePaths()));
        data.put("summary", way.summary());
        data.put(WRITTEN_AS, "record");
        theClass.extras.forEach(data::putIfAbsent);
        return new Ending(ToolResponse.success(data, ResponseMeta.builder()
            .totalCount(result.modifiedFilePaths().size())
            .returnedCount(result.modifiedFilePaths().size())
            .suggestedNextTools(List.of(
                "compile_workspace to verify the whole workspace (this gate checked the modified files only)",
                "refactoring(action=undo) with the undoChangeId takes the record and the change before it back"))
            .build()), null);
    }

    /** A file's text now; the empty text for a file that is not there. */
    private static String textOf(IJdtService service, String path) throws java.io.IOException {
        java.nio.file.Path file = service.getPathUtils().resolve(path);
        return java.nio.file.Files.exists(file) ? java.nio.file.Files.readString(file) : "";
    }
}
