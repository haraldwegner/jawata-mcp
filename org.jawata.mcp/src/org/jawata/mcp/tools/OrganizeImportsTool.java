package org.jawata.mcp.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.manipulation.OrganizeImportsOperation;
import org.eclipse.jdt.core.search.TypeNameMatch;
import org.eclipse.jface.text.Document;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.text.edits.ReplaceEdit;
import org.eclipse.text.edits.TextEdit;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.shared.CompilationProblems;
import org.jawata.mcp.tools.shared.HeadlessJdtConfig;
import org.jawata.mcp.tools.shared.UnresolvedFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Organize imports in a Java file, a project, or the whole workspace.
 *
 * <p>Sprint 14b: auto-applies by default via
 * {@link AbstractApplyingRefactoringTool}. A file whose imports are already
 * organized short-circuits with {@code hasChanges: false} and no edit.</p>
 *
 * <p>Sprint 25 (spec D1a item 3): the work is done by JDT's own
 * {@link OrganizeImportsOperation} — a PUBLIC manipulation API, the same engine
 * behind the IDE's Source → Organize Imports and the jdt.ls language server.
 * The original implementation removed-and-sorted only — and its unused-import
 * detection had a proven defect: the reference walker visited the import
 * declarations themselves, so every import marked itself "used" and nothing was
 * ever removed. The JDT operation removes genuinely unused imports (including
 * unused static imports) and honors the project's configured import order and
 * on-demand thresholds.</p>
 *
 * <h2>Sprint 28d-rescue (stage 1): {@code optimize_imports_workspace} folded in here</h2>
 *
 * <p>The two tools did one job at two scopes, so the scope becomes a parameter. What
 * makes this more than a registration change is that the folded tool carried its OWN
 * import engine — a second hand-rolled walker, sorting into its own fixed
 * java/javax/other/static order rather than the project's configured one, and keeping
 * every static and on-demand import because it did not track their use. Two engines for
 * one job disagree, and this pair had already disagreed once: the defect described
 * above is the SAME reimplementation, and the folded copy carried a comment explaining
 * how it avoided that specific bug. Folding the scope in while leaving the engine
 * behind would have kept both.</p>
 *
 * <p>So a project or workspace run is now the same JDT operation, per file, gathered
 * into ONE change with ONE undo handle. That is also a capability the folded tool never
 * had: it wrote each file in place through a working copy, so a sweep across 800 files
 * had no way back. A file whose edit cannot be computed is SKIPPED and named in the
 * response rather than failing the sweep — a broad run must not be all-or-nothing on
 * one bad file, and a skip nobody can see is the silent-degradation class this product
 * exists to refuse.</p>
 *
 * <p>THE ADD-MISSING-IMPORTS HALF WORKS (jawata-mcp#16, closed). It did not for two
 * releases: the unlocated preference was {@code org.eclipse.jdt.ui.typefilter.enabled},
 * which {@code TypeNameMatchCollector.getStringMatchers} hands straight to
 * {@code new StringTokenizer(str, ";")}. Only the ADD path reaches it, because only an
 * add runs a type-name SEARCH — which is exactly why removing and sorting always worked.
 * It is seeded in {@link org.jawata.mcp.tools.shared.HeadlessJdtConfig}; the record in
 * {@code test-resources/parity/organize-imports/DIVERGENCES.md} carries the hunt.</p>
 *
 * <p>What it still will not do is GUESS. An ambiguous simple name — {@code List} is
 * {@code java.util.List} and {@code java.awt.List} — is left out rather than picked,
 * which is what jdt.ls does with no UI to ask. Every declined name is REPORTED, in
 * {@code declinedAmbiguous} with its line and its candidates (REL44-13): declined silently,
 * the answer for a file whose only problem was an ambiguous name read
 * {@code hasChanges=false, importsAdded=0} — word for word an already-organised file.</p>
 *
 * <p>And what it never LOOKS for is reported too (REL44-27): JDT's engine adds type imports
 * and never searches for static members, so every name an import could have resolved that a
 * run left unresolved is listed in {@code unresolved}, read off the compiler's own problems.</p>
 */
public class OrganizeImportsTool extends AbstractApplyingRefactoringTool {

    private static final Logger log = LoggerFactory.getLogger(OrganizeImportsTool.class);

    private static final List<String> SCOPES = List.of("file", "project", "workspace");

    public OrganizeImportsTool(Supplier<IJdtService> serviceSupplier,
                               RefactoringChangeCache changeCache) {
        super(serviceSupplier, changeCache);
    }

    @Override
    public String getName() {
        return "organize_imports";
    }

    @Override
    public String getDescription() {
        return """
            Organize imports: add missing, remove unused, sort (undoable).
            scope=file (default, filePath) | project (projectKey; default first loaded) | workspace.
            Ambiguous names are not guessed (declinedAmbiguous); static members are never added (unresolved).
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("scope", Map.of(
            "type", "string",
            "enum", SCOPES,
            "description", "Default file."));
        properties.put("filePath", Map.of(
            "type", "string",
            "description", "scope=file: source file."));
        schema.put("properties", properties);
        // NO `required` list: filePath is required for one scope of three, and a JSON
        // schema cannot say that. The check lives in prepareChange, where it can name
        // the scope it is talking about.
        return withAutoApply(withProjectKey(schema));
    }

    @Override
    protected Preparation prepareChange(IJdtService service, JsonNode arguments) throws Exception {
        String scope = getStringParam(arguments, "scope", "file");
        if (!SCOPES.contains(scope)) {
            return Preparation.fail(ToolResponse.invalidParameter("scope",
                "Unknown scope '" + scope + "'. Allowed: " + SCOPES));
        }
        return "file".equals(scope)
            ? prepareOneFile(service, arguments)
            : prepareSweep(service, arguments, scope);
    }

    // ---------------------------------------------------------------- scope=file

    private Preparation prepareOneFile(IJdtService service, JsonNode arguments) throws Exception {
        String filePath = getStringParam(arguments, "filePath");
        if (filePath == null || filePath.isBlank()) {
            return Preparation.fail(ToolResponse.invalidParameter("filePath",
                "Required for scope=file (the default). For a whole project or the whole"
                    + " workspace pass scope=project or scope=workspace instead, and no"
                    + " filePath."));
        }

        Path path = Path.of(filePath);
        ICompilationUnit cu = service.getCompilationUnit(path);
        if (cu == null) {
            return Preparation.fail(UnresolvedFile.fileNotFound(service.allProjects(), filePath));
        }

        HeadlessJdtConfig.ensureInitialized();
        Organized organized = organize(cu);

        if (!organized.hasChanges()) {
            // Already organized (or nothing to do) — success no-op, same shape as before.
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("operation", getName());
            data.put("scope", "file");
            data.put("applied", false);
            data.put("hasChanges", false);
            data.put("filePath", service.getPathUtils().formatPath(path));
            data.put("totalImports", organized.totalImports());
            data.put("importsAdded", 0);
            data.put("importsRemoved", 0);
            putDeclined(data, organized.declined());
            putUnresolved(data, organized.unresolved());
            return Preparation.fail(ToolResponse.success(data, ResponseMeta.builder()
                .suggestedNextTools(List.of(
                    "get_diagnostics to check for remaining issues"))
                .build()));
        }

        IFile file = (IFile) cu.getResource();
        Change change = ChangeEngine.fromFileEdits("organize imports",
            Map.of(file, List.of(organized.edit())));

        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("scope", "file");
        extras.put("filePath", service.getPathUtils().formatPath(path));
        extras.put("hasChanges", true);
        extras.put("totalImports", organized.totalImports());
        extras.put("importsAdded", organized.added());
        extras.put("importsRemoved", organized.removed());
        String importBlock = previewImportBlock(cu, organized.edit());
        // 28h z121: an import moved into order is a changed line, so it is counted and said.
        int reordered = reordered(cu.getSource(), importBlock);
        extras.put("importsReordered", reordered);
        extras.put("organizedImportBlock", importBlock);
        putDeclined(extras, organized.declined());
        putUnresolved(extras, organized.unresolved());
        // 28h-bugfixes 2e W20a (row 28hb-257): the compile gate says whether THIS change brought a new error, and a file whose names
        // were unresolved before the run brings none. So an answer that lists unresolved or declined names does not also say the
        // compile was verified: the file does not compile, and the answer says why.
        int stillOpen = organized.declined().size() + (organized.unresolved() == null ? 0 : organized.unresolved().size());
        if (stillOpen > 0) {
            extras.put("compileVerified", false);
            extras.put("verificationNote", "the change itself brought no new compiler error, but the file does not compile yet: " + stillOpen
                + " name(s) are still unresolved, see unresolved and declinedAmbiguous");
        }

        String summary = "organize imports (" + organized.added() + " added, "
            + organized.removed() + " removed, " + reordered + " reordered)";
        log.debug("organize_imports via JDT OrganizeImportsOperation: {}", summary);
        return Preparation.of(change, summary, extras);
    }

    // ------------------------------------------------- scope=project | workspace

    private Preparation prepareSweep(IJdtService service, JsonNode arguments, String scope)
            throws Exception {
        List<ICompilationUnit> targets = new ArrayList<>();
        if ("project".equals(scope)) {
            LoadedProject project = pickProject(service, arguments);
            if (project == null) {
                return Preparation.fail(ToolResponse.invalidParameter("projectKey",
                    "No such project, and no project is loaded to fall back to."
                        + " Use project(action=list)."));
            }
            targets.addAll(compilationUnitsOf(project.javaProject()));
        } else {
            for (LoadedProject project : service.allProjects()) {
                targets.addAll(compilationUnitsOf(project.javaProject()));
            }
        }

        HeadlessJdtConfig.ensureInitialized();

        Map<IFile, List<TextEdit>> edits = new LinkedHashMap<>();
        List<Map<String, Object>> modified = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        List<Map<String, Object>> declined = new ArrayList<>();
        List<Map<String, Object>> unresolved = new ArrayList<>();
        List<String> unchecked = new ArrayList<>();
        int added = 0;
        int removed = 0;

        for (ICompilationUnit cu : targets) {
            String where = pathOf(service, cu);
            try {
                Organized organized = organize(cu);
                // Before the no-change check: a file whose ONLY finding is an ambiguous name
                // is exactly the file a caller cannot otherwise find (REL44-13).
                for (Map<String, Object> name : organized.declined()) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("filePath", where);
                    entry.putAll(name);
                    declined.add(entry);
                }
                if (organized.unresolved() == null) {
                    unchecked.add(where);
                } else {
                    for (Map<String, Object> name : organized.unresolved()) {
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("filePath", where);
                        entry.putAll(name);
                        unresolved.add(entry);
                    }
                }
                if (!organized.hasChanges()) {
                    continue;
                }
                if (!(cu.getResource() instanceof IFile file)) {
                    continue;
                }
                edits.put(file, List.of(organized.edit()));
                added += organized.added();
                removed += organized.removed();
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("filePath", where);
                entry.put("importsAdded", organized.added());
                entry.put("importsRemoved", organized.removed());
                modified.add(entry);
            } catch (Exception | LinkageError e) {
                // NAMED, not swallowed. The known headless add-imports defect lands
                // here, and so would anything else one file can do; a sweep that
                // silently produced a short list would be indistinguishable from a
                // sweep that found nothing wrong.
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("filePath", where);
                entry.put("reason", e.toString());
                skipped.add(entry);
                log.debug("organize_imports skipped {}: {}", where, e.toString());
            }
        }

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("scope", scope);
        counts.put("filesProcessed", targets.size());
        counts.put("filesChanged", modified.size());
        counts.put("importsAdded", added);
        counts.put("importsRemoved", removed);
        counts.put("changedFiles", modified);
        // BOTH keys, and the second is not redundant. `optimize_imports_workspace`
        // documented its result as carrying `modifiedFiles`, and the rename map sends
        // its callers here — where they would have found a successful call, no error,
        // and nothing under the key they read. A caller redirected into a payload that
        // silently answers "nothing changed" is worse served than one that was not
        // redirected at all. Same judgement as FindNamingViolationsTool keeping
        // `filesScanned` when it split the count in two.
        counts.put("modifiedFiles", modified);
        counts.put("skippedFiles", skipped);
        putDeclined(counts, declined);
        putUnresolved(counts, unresolved);
        if (!unchecked.isEmpty()) {
            counts.put("unresolvedNotCheckedIn", unchecked);
        }

        if (edits.isEmpty()) {
            Map<String, Object> data = new LinkedHashMap<>(counts);
            data.put("operation", getName());
            data.put("applied", false);
            data.put("hasChanges", false);
            return Preparation.fail(ToolResponse.success(data, ResponseMeta.builder()
                .totalCount(0)
                .returnedCount(0)
                .build()));
        }

        Change change = ChangeEngine.fromFileEdits("organize imports (" + scope + ")", edits);
        Map<String, Object> extras = new LinkedHashMap<>(counts);
        extras.put("hasChanges", true);
        String summary = "organize imports across " + modified.size() + " file(s) ("
            + added + " added, " + removed + " removed"
            + (skipped.isEmpty() ? "" : ", " + skipped.size() + " skipped") + ")";
        return Preparation.of(change, summary, extras);
    }

    // ------------------------------------------------------------------ the engine

    /**
     * What one file's organize produced. A null edit means nothing to do; {@code declined}
     * holds every ambiguous name the headless policy left out, which is NOT a change and is
     * reported whether or not anything else changed.
     */
    private record Organized(TextEdit edit, int added, int removed, int totalImports,
                             List<Map<String, Object>> declined, List<Map<String, Object>> unresolved) {
        boolean hasChanges() {
            return edit != null
                && (edit.hasChildren() || edit.getLength() > 0 || added > 0 || removed > 0);
        }
    }

    /**
     * {@code unresolved} and what it means, when the run left any name an import could fix;
     * {@code null} means the check could not be made, and says so.
     */
    private static void putUnresolved(Map<String, Object> data,
                                      List<Map<String, Object>> unresolved) {
        if (unresolved == null) {
            data.put("unresolvedNotChecked", "this run added an on-demand import, whose reach a"
                + " simple name cannot be checked against — get_diagnostics answers instead");
            return;
        }
        if (unresolved.isEmpty()) {
            return;
        }
        data.put("unresolved", unresolved);
        data.put("unresolvedNote", unresolved.size() + " name(s) are still unresolved after this"
            + " run and no import was added for them: a static member (this engine never searches"
            + " for those), a type not on the classpath, or a misspelling. The compiler's own"
            + " message is given with each.");
    }

    /** {@code declinedAmbiguous} and what to do about it, when anything was declined. */
    private static void putDeclined(Map<String, Object> data, List<Map<String, Object>> declined) {
        if (declined.isEmpty()) {
            return;
        }
        data.put("declinedAmbiguous", declined);
        data.put("declinedNote", declined.size() + " name(s) left unresolved because more than"
            + " one type matches — this tool never guesses between them. Add the import you"
            + " mean by hand; the candidates are listed with each name.");
    }

    /**
     * ONE file through JDT's own operation — the single place the engine is named, so
     * every scope runs the same one. That is the point of the fold.
     */
    private static Organized organize(ICompilationUnit cu) throws Exception {
        // Parse with bindings — the operation resolves references to decide used/unused and to
        // find candidates for missing imports — and with the compile problems computed, because
        // REL44-27 reads them. That is CompilationProblems' whole job, so this reads through it
        // rather than keeping a second copy of the parse (the C20 architect watch).
        CompilationUnit ast = CompilationProblems.parse(cu);
        if (ast == null) {
            throw new IllegalStateException(cu.getElementName() + " could not be parsed, so its"
                + " imports cannot be organised");
        }

        // Headless ambiguity policy: never guess between candidates — skip them
        // (returning an empty choice), exactly what jdt.ls does without a UI. What it
        // skips is RECORDED, name, line and candidates, so the answer can say so (REL44-13).
        List<Map<String, Object>> declined = new ArrayList<>();
        NameScope fileScope = NameScope.of(cu);
        OrganizeImportsOperation.IChooseImportQuery skipAmbiguous = (openChoices, ranges) -> {
            List<TypeNameMatch> chosen = new ArrayList<>();
            for (int i = 0; i < openChoices.length; i++) {
                if (openChoices[i] == null) {
                    continue;
                }
                // 28h z121: a build tool's shaded copy of a library is never the type meant, so it is not a candidate.
                TypeNameMatch[] candidates = java.util.Arrays.stream(openChoices[i])
                    .filter(candidate -> !candidate.getFullyQualifiedName().contains(".internal.impldep."))
                    // 28hb-144: a type the file cannot name from its place (nor through an enclosing type) is no candidate, so it never makes a name ambiguous.
                    .filter(candidate -> {
                        try {
                            return candidate.getType() == null || fileScope.mayImport(candidate.getType());
                        } catch (JavaModelException e) {
                            throw new IllegalStateException("the accessibility of " + candidate.getFullyQualifiedName()
                                + " could not be read", e);
                        }
                    })
                    .toArray(TypeNameMatch[]::new);
                if (candidates.length == 1) {
                    chosen.add(candidates[0]);
                    continue;
                }
                if (candidates.length == 0) {
                    continue;
                }
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("name", candidates[0].getSimpleTypeName());
                if (ranges != null && i < ranges.length && ranges[i] != null) {
                    entry.put("line", ast.getLineNumber(ranges[i].getOffset()));
                }
                List<String> names = new ArrayList<>();
                for (TypeNameMatch candidate : candidates) {
                    names.add(candidate.getFullyQualifiedName());
                }
                entry.put("candidates", names);
                declined.add(entry);
            }
            return chosen.toArray(new TypeNameMatch[0]);
        };
        OrganizeImportsOperation operation = new OrganizeImportsOperation(
            cu, ast, /* ignoreLowerCaseNames */ true, /* save */ false,
            /* allowSyntaxErrors */ true, skipAmbiguous);

        TextEdit edit = operation.createTextEdit(new NullProgressMonitor());
        // An import the file may not have (a type it cannot name, or a name an inherited member type already supplies) is taken out of the edit.
        NameScope scope = NameScope.afterEdit(cu, edit);
        List<String> refused = new ArrayList<>();
        for (String line : addedTypeImports(cu, edit)) {
            if (scope.refuses(line.replaceFirst("^import\\s+", "").replace(";", "").trim())) {
                refused.add(line);
            }
        }
        if (!refused.isEmpty()) {
            edit = withoutImportLines(cu, edit, refused);
        }
        // 28h-bugfixes 2e W20a (row 28hb-257): a name the JDK also has is not guessed. JDT adds an import at once when its name search
        // returns one type, and asks only when it returns several. Measured on the running engine, the search returned no JDK type at
        // all, so for UncheckedIOException it returned Gradle's class alone and that was imported. The JDK is therefore asked directly,
        // through the project's own class path and not through the search: where it has a public type of the name, the import is taken
        // out again and the name is declined, with both candidates.
        List<String> guessed = new ArrayList<>();
        for (String line : addedTypeImports(cu, edit)) {
            String added = line.replaceFirst("^import\\s+", "").replace(";", "").trim();
            if (added.startsWith("java.")) {
                continue;
            }
            String simple = added.substring(added.lastIndexOf('.') + 1);
            List<String> inTheJdk = jdkTypesNamed(cu.getJavaProject(), simple);
            if (inTheJdk.isEmpty()) {
                continue;
            }
            guessed.add(line);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", simple);
            List<String> candidates = new ArrayList<>(inTheJdk);
            candidates.add(added);
            entry.put("candidates", candidates);
            entry.put("note", "the name search returned " + added + " alone, and the JDK has a type of this name too");
            declined.add(entry);
        }
        if (!guessed.isEmpty()) {
            edit = withoutImportLines(cu, edit, guessed);
        }
        // 2e W20a: an import whose name the file still uses stays. JDT drops the import of a name it could not resolve and its search
        // did not find, which is what removed java.net.URI from a file whose lambda used it: the lambda's own type was not imported
        // yet, so nothing in its body was resolved, and the search returned no JDK type.
        List<String> kept = usedButDropped(cu, ast, edit);
        if (!kept.isEmpty()) {
            edit = withImportLines(cu, edit, kept);
        }
        List<Map<String, Object>> unresolved = stillUnresolved(cu, ast, edit, declined, scope);
        return new Organized(edit, operation.getNumberOfImportsAdded() - refused.size() - guessed.size(),
            operation.getNumberOfImportsRemoved() - kept.size(), ast.imports().size(), List.copyOf(declined), unresolved);
    }

    /**
     * The public types of the JDK's own {@code java.} packages that have this simple name, read from the project's class path and not from
     * the name search (2e W20a): the search of a running engine was measured to return no JDK type, and a decision between candidates
     * must not rest on what it left out.
     */
    private static List<String> jdkTypesNamed(org.eclipse.jdt.core.IJavaProject project, String simpleName) throws JavaModelException {
        List<String> found = new ArrayList<>();
        if (project == null) {
            return found;
        }
        for (org.eclipse.jdt.core.IPackageFragmentRoot root : project.getAllPackageFragmentRoots()) {
            String archive = root.getPath().lastSegment();
            // the JDK's own image (one root per module of it) or, for an older JDK, its rt.jar; no other library holds java. packages
            if (root.getKind() != org.eclipse.jdt.core.IPackageFragmentRoot.K_BINARY || archive == null
                    || !(archive.equals("jrt-fs.jar") || archive.equals("rt.jar"))) {
                continue;
            }
            for (org.eclipse.jdt.core.IJavaElement child : root.getChildren()) {
                if (child instanceof org.eclipse.jdt.core.IPackageFragment fragment && fragment.getElementName().startsWith("java.")) {
                    org.eclipse.jdt.core.IOrdinaryClassFile classFile = fragment.getOrdinaryClassFile(simpleName + ".class");
                    if (classFile.exists() && org.eclipse.jdt.core.Flags.isPublic(classFile.getType().getFlags())) {
                        found.add(fragment.getElementName() + "." + simpleName);
                    }
                }
            }
        }
        return found;
    }

    /**
     * The single-type imports this run takes out although the file still uses their name (2e W20a): the name stands somewhere in the
     * file's code as a name the compiler could not resolve. A name that resolves and is unused has no such use, so an unused import is
     * still removed.
     */
    private static List<String> usedButDropped(ICompilationUnit cu, CompilationUnit ast, TextEdit edit) throws Exception {
        java.util.Set<String> after = new java.util.HashSet<>(importLines(previewImportBlock(cu, edit)));
        List<String> dropped = new ArrayList<>();
        for (String line : importLines(cu.getSource())) {
            if (!after.contains(line) && !line.startsWith("import static ") && !line.endsWith(".*;")) {
                dropped.add(line);
            }
        }
        if (dropped.isEmpty()) {
            return dropped;
        }
        java.util.Set<String> usedUnresolved = new java.util.HashSet<>();
        ast.accept(new org.eclipse.jdt.core.dom.ASTVisitor() {
            @Override
            public boolean visit(org.eclipse.jdt.core.dom.ImportDeclaration node) {
                return false;
            }

            @Override
            public boolean visit(org.eclipse.jdt.core.dom.SimpleName node) {
                if (node.resolveBinding() == null) {
                    usedUnresolved.add(node.getIdentifier());
                }
                return true;
            }
        });
        dropped.removeIf(line -> !usedUnresolved.contains(line.substring(line.lastIndexOf('.') + 1).replace(";", "").trim()));
        return dropped;
    }

    /**
     * The edit, with the given import lines put back into the text it produces (2e W20a): each before the first import that sorts after
     * it, after the last import where none does, and after the package line where the run left no import at all.
     */
    private static TextEdit withImportLines(ICompilationUnit cu, TextEdit edit, List<String> lines) throws Exception {
        String original = cu.getSource();
        Document preview = new Document(original);
        edit.copy().apply(preview);
        String text = preview.get();
        for (String line : lines) {
            int before = -1;
            int afterTheLast = -1;
            int offset = 0;
            for (String existing : text.split("\n", -1)) {
                String trimmed = existing.trim();
                if (trimmed.startsWith("import ") && !trimmed.startsWith("import static ")) {
                    if (before < 0 && trimmed.compareTo(line) > 0) {
                        before = offset;
                    }
                    afterTheLast = Math.min(text.length(), offset + existing.length() + 1);
                }
                offset += existing.length() + 1;
            }
            int at = before >= 0 ? before : afterTheLast;
            if (at >= 0) {
                text = text.substring(0, at) + line + "\n" + text.substring(at);
                continue;
            }
            java.util.regex.Matcher packageLine = java.util.regex.Pattern.compile("(?m)^\\s*package\\s+[^;]+;[^\\n]*\\n").matcher(text);
            if (packageLine.find()) {
                String rest = text.substring(packageLine.end());
                text = text.substring(0, packageLine.end()) + "\n" + line + "\n" + (rest.startsWith("\n") ? "" : "\n") + rest;
            } else {
                text = line + "\n\n" + text;
            }
        }
        return new ReplaceEdit(0, original.length(), text);
    }

    /**
     * REL44-27 — every name an import could have fixed that this run left unresolved.
     *
     * <p>JDT's engine adds TYPE imports and never searches for static members, so a file
     * calling {@code max(a, b)} with no static import came back {@code hasChanges=false,
     * importsAdded=0} with the error still in it: the same silence REL44-13 removed for an
     * ambiguous type, from a name the engine never looks for. So the compiler's own problems
     * on the parsed file are read for the import-fixable kinds — an unresolved type, an
     * unqualified call to an undefined method, an unqualified unknown name — and every one
     * the run did not just import, and that is not already listed as declined, is reported.</p>
     *
     * @return the names, empty when none; {@code null} when the run added an ON-DEMAND
     *     import, whose reach a simple name cannot be checked against — reported as not
     *     checked rather than guessed
     */
    private static List<Map<String, Object>> stillUnresolved(ICompilationUnit cu,
            CompilationUnit ast, TextEdit edit, List<Map<String, Object>> declined,
            NameScope scope) {
        java.util.Set<String> before = new java.util.HashSet<>();
        for (Object o : ast.imports()) {
            org.eclipse.jdt.core.dom.ImportDeclaration d = (org.eclipse.jdt.core.dom.ImportDeclaration) o;
            before.add((d.isStatic() ? "static " : "") + d.getName().getFullyQualifiedName()
                + (d.isOnDemand() ? ".*" : ""));
        }
        java.util.Set<String> resolvedByRun = new java.util.HashSet<>();
        for (Map<String, Object> d : declined) {
            resolvedByRun.add(String.valueOf(d.get("name")));
        }
        if (edit != null) {
            for (String line : previewImportBlock(cu, edit).split("\n")) {
                String imported = line.replaceFirst("^import\\s+", "").replace(";", "").trim();
                if (imported.isEmpty() || before.contains(imported)) {
                    continue;
                }
                if (imported.endsWith(".*")) {
                    return null;
                }
                resolvedByRun.add(imported.substring(imported.lastIndexOf('.') + 1));
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (org.eclipse.jdt.core.compiler.IProblem problem : ast.getProblems()) {
            String name = importableName(ast, problem);
            // A name an inherited member type supplies resolves by inheritance once the superclass is imported.
            if (name == null || resolvedByRun.contains(name) || scope.suppliesByInheritance(name)
                    || !seen.add(name)) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", name);
            entry.put("line", problem.getSourceLineNumber());
            entry.put("problem", problem.getMessage());
            out.add(entry);
        }
        return List.copyOf(out);
    }

    /** The simple name an import could resolve at {@code problem}, or null for any other problem. */
    private static String importableName(CompilationUnit ast,
            org.eclipse.jdt.core.compiler.IProblem problem) {
        int start = problem.getSourceStart();
        int length = problem.getSourceEnd() - start + 1;
        if (start < 0 || length <= 0) {
            return null;
        }
        org.eclipse.jdt.core.dom.ASTNode node =
            org.eclipse.jdt.core.dom.NodeFinder.perform(ast, start, length);
        switch (problem.getID()) {
            case org.eclipse.jdt.core.compiler.IProblem.UndefinedType: {
                if (node instanceof org.eclipse.jdt.core.dom.SimpleType t) {
                    node = t.getName();
                }
                return node instanceof org.eclipse.jdt.core.dom.SimpleName n
                        && !(n.getParent() instanceof org.eclipse.jdt.core.dom.QualifiedName)
                        && !(n.getParent() instanceof org.eclipse.jdt.core.dom.QualifiedType)
                    ? n.getIdentifier() : null;
            }
            case org.eclipse.jdt.core.compiler.IProblem.UndefinedMethod: {
                for (org.eclipse.jdt.core.dom.ASTNode n = node; n != null; n = n.getParent()) {
                    if (n instanceof org.eclipse.jdt.core.dom.MethodInvocation call) {
                        return call.getExpression() == null ? call.getName().getIdentifier() : null;
                    }
                }
                return null;
            }
            case org.eclipse.jdt.core.compiler.IProblem.UndefinedName:
            case org.eclipse.jdt.core.compiler.IProblem.UnresolvedVariable: {
                return node instanceof org.eclipse.jdt.core.dom.SimpleName n
                        && !(n.getParent() instanceof org.eclipse.jdt.core.dom.QualifiedName)
                        && !(n.getParent() instanceof org.eclipse.jdt.core.dom.FieldAccess)
                    ? n.getIdentifier() : null;
            }
            default:
                return null;
        }
    }

    /** The single-type import lines this run adds: in the organized block, not in the file as it stands. */
    private static List<String> addedTypeImports(ICompilationUnit cu, TextEdit edit) throws Exception {
        java.util.Set<String> before = new java.util.HashSet<>(importLines(cu.getSource()));
        List<String> added = new ArrayList<>();
        for (String line : previewImportBlock(cu, edit).split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !before.contains(trimmed) && !trimmed.startsWith("import static ")
                    && !trimmed.endsWith(".*;")) {
                added.add(trimmed);
            }
        }
        return added;
    }

    /** The edit, with the given import lines taken out of the text it produces; nothing else changes. */
    private static TextEdit withoutImportLines(ICompilationUnit cu, TextEdit edit, List<String> lines)
            throws Exception {
        String original = cu.getSource();
        Document preview = new Document(original);
        edit.copy().apply(preview);
        String text = preview.get();
        for (String line : lines) {
            int at = text.indexOf(line);
            if (at < 0) {
                throw new IllegalStateException("the organized imports lack " + line);
            }
            int start = text.lastIndexOf('\n', at) + 1;
            int end = text.indexOf('\n', at);
            text = text.substring(0, start) + (end < 0 ? "" : text.substring(end + 1));
        }
        return new ReplaceEdit(0, original.length(), text);
    }

    /** How many of the imports kept by an organize moved: those not in the longest run that kept its order. */
    private static int reordered(String source, String organizedBlock) {
        List<String> before = importLines(source);
        List<String> after = importLines(organizedBlock);
        before.retainAll(after);
        after.retainAll(before);
        int[] longest = new int[after.size() + 1];
        for (String line : before) {
            int diagonal = 0;
            for (int j = 1; j <= after.size(); j++) {
                int above = longest[j];
                longest[j] = line.equals(after.get(j - 1)) ? diagonal + 1 : Math.max(above, longest[j - 1]);
                diagonal = above;
            }
        }
        return before.size() - longest[after.size()];
    }

    private static List<String> importLines(String text) {
        return text.lines().map(String::trim).filter(line -> line.startsWith("import ")).distinct()
            .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    /** The organized import block, for the response: apply the edit to a copy. */
    private static String previewImportBlock(ICompilationUnit cu, TextEdit edit) {
        try {
            Document preview = new Document(cu.getSource());
            edit.copy().apply(preview);
            List<String> importLines = new ArrayList<>();
            for (String lineText : preview.get().split("\n", -1)) {
                String trimmed = lineText.trim();
                if (trimmed.startsWith("import ")) {
                    importLines.add(trimmed);
                }
            }
            return String.join("\n", importLines);
        } catch (Exception e) {
            log.debug("organized-import preview failed: {}", e.getMessage());
            return "";
        }
    }

    private static String pathOf(IJdtService service, ICompilationUnit cu) {
        try {
            return service.getPathUtils().formatPath(
                cu.getResource().getLocation().toFile().toPath());
        } catch (Exception e) {
            return cu.getElementName();
        }
    }

    private static List<ICompilationUnit> compilationUnitsOf(IJavaProject project)
            throws Exception {
        List<ICompilationUnit> out = new ArrayList<>();
        for (IPackageFragmentRoot root : project.getPackageFragmentRoots()) {
            if (root.getKind() != IPackageFragmentRoot.K_SOURCE) {
                continue;
            }
            for (IJavaElement child : root.getChildren()) {
                if (child instanceof IPackageFragment pkg) {
                    out.addAll(List.of(pkg.getCompilationUnits()));
                }
            }
        }
        return out;
    }

    private LoadedProject pickProject(IJdtService service, JsonNode arguments) {
        String projectKey = getStringParam(arguments, "projectKey");
        if (projectKey != null && !projectKey.isBlank()) {
            return service.getProject(projectKey).orElse(null);
        }
        return service.allProjects().stream().findFirst().orElse(null);
    }
}
