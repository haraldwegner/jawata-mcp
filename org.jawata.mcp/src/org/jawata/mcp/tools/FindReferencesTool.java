package org.jawata.mcp.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IField;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.search.SearchMatch;
import org.jawata.core.IJdtService;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.fqn.FqnResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Find all references to a symbol across the project.
 * Uses JDT SearchEngine for fast indexed search.
 */
public class FindReferencesTool extends AbstractTool {

    private static final Logger log = LoggerFactory.getLogger(FindReferencesTool.class);

    public FindReferencesTool(Supplier<IJdtService> serviceSupplier) {
        super(serviceSupplier);
    }

    @Override
    public String getName() {
        return "find_references";
    }

    @Override
    public String getDescription() {
        return """
            Find all references to a symbol across the project.

            INPUT CONTRACT: TWO alternative invocation forms (Sprint 14 /
            bugs.md #12 — both halves shipped in v1.8.0):

            (a) Position-based — pass (filePath, line, column). The triple
                is required and must point at a declared symbol (type,
                method, field, etc.). ZERO-BASED coordinates.

            (b) FQN-based (v1.8.0) — pass `symbol` instead of position. The
                resolver handles three forms:
                  - Type:                   "com.foo.Bar"
                  - Method (any overload):  "com.foo.Bar#methodName"
                  - Method (one overload):  "com.foo.Bar#methodName(int,java.lang.String)"
                  - Field:                  "com.foo.Bar#fieldName"
                Plus `scope`: "workspace" (default) searches every loaded
                project; "project" requires `projectKey` and scopes the FQN
                lookup to that one project.

            OUTPUT: List of reference locations with context. Row `line` and
            `column` are ZERO-BASED, declared by the top-level `lineBase: 0`
            (add 1 for an editor line).

            Requires load_project to be called first.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("filePath", Map.of(
            "type", "string",
            "description", "Path to source file (position-based form)."));
        properties.put("line", Map.of(
            "type", "integer",
            "description", "Zero-based line number (position-based form)."));
        properties.put("column", Map.of(
            "type", "integer",
            "description", "Zero-based column number (position-based form)."));
        properties.put("symbol", Map.of(
            "type", "string",
            "description", "Sprint 14 FQN form (bugs.md #12 capability half): 'com.foo.Bar' (type) or 'com.foo.Bar#method' or 'com.foo.Bar#method(int,java.lang.String)' or 'com.foo.Bar#field'."));
        properties.put("scope", Map.of(
            "type", "string",
            "enum", List.of("workspace", "project"),
            "description", "FQN-form scope: 'workspace' (default) or 'project' (requires projectKey)."));
        properties.put("maxResults", Map.of(
            "type", "integer",
            "description", "Max references to return (default 100)."));
        schema.put("properties", properties);
        return withProjectKey(schema);
    }

    @Override
    protected ToolResponse executeWithService(IJdtService service, JsonNode arguments) {
        int maxResults = getIntParam(arguments, "maxResults", 100);
        maxResults = Math.min(Math.max(maxResults, 1), 1000);

        // Sprint 23 (C13 decision B): per-row projection, validated up front.
        List<String> fields;
        try {
            fields = org.jawata.mcp.tools.shared.FieldsProjection.parse(arguments);
        } catch (IllegalArgumentException e) {
            return ToolResponse.invalidParameter("fields", e.getMessage());
        }
        ToolResponse unresolved = org.jawata.mcp.tools.shared.UnresolvedFile.ofTheFileNamed(service, arguments);
        if (unresolved != null) {
            return unresolved;
        }

        try {
            // Sprint 14 Phase B.2 (bugs.md #12 capability half): FQN form
            // wins when `symbol` is provided. Otherwise fall back to the
            // position-based form (kept verbatim — additive change).
            String symbol = getStringParam(arguments, "symbol");
            IJavaElement element;
            // mcp#46: every element the caller's address denotes. One for a position or a
            // specific overload; several when a bare `Type#member` names an overload set,
            // which is the form the schema promises covers "any overload".
            List<IJavaElement> targets;
            if (symbol != null && !symbol.isBlank()) {
                String scopeRaw = getStringParam(arguments, "scope", "workspace");
                FqnResolver.Scope scope;
                try {
                    scope = FqnResolver.Scope.valueOf(scopeRaw.toUpperCase());
                } catch (IllegalArgumentException e) {
                    return ToolResponse.invalidParameter("scope",
                        "Must be 'workspace' or 'project'; got '" + scopeRaw + "'");
                }
                String projectKey = getStringParam(arguments, "projectKey");
                // mcp#46: EVERY element the name denotes, which for a bare `Type#member`
                // means every overload. Resolving to one and reporting its correct zero as
                // the member's answer made a partial search indistinguishable from a real
                // absence — measured on a two-overload method with a live caller.
                targets = FqnResolver.resolveAll(symbol, service, scope, projectKey);
                if (targets.isEmpty()) {
                    // Sprint 24 (D2): the miss carries its own correction.
                    return org.jawata.mcp.tools.shared.ResolveOrRelocate.miss(
                        service, symbol, scopeRaw);
                }
                element = targets.get(0);
            } else {
                String filePath = getStringParam(arguments, "filePath");
                if (filePath == null || filePath.isBlank()) {
                    return ToolResponse.invalidParameter("filePath",
                        "Required parameter missing — pass either (filePath, line, column) or symbol");
                }
                int line = getIntParam(arguments, "line", -1);
                int column = getIntParam(arguments, "column", -1);
                if (line < 0) {
                    return ToolResponse.invalidParameter("line", "Must be >= 0 (zero-based)");
                }
                if (column < 0) {
                    return ToolResponse.invalidParameter("column", "Must be >= 0 (zero-based)");
                }
                Path path = Path.of(filePath);
                element = service.getElementAtPosition(path, line, column);
                if (element == null) {
                    return ToolResponse.symbolNotFound("No symbol found at position");
                }
                // A POSITION names exactly one element — there is nothing to union.
                targets = List.of(element);
            }

            // Use SearchService for indexed reference search. The COUNTED form:
            // this tool publishes a total, and the capped list's size is not one.
            // mcp#46: the UNION over every overload the address named. One target is the
            // overwhelmingly common case and behaves exactly as before; the loop exists
            // because the alternative was searching one overload and publishing its zero
            // as the member's answer.
            List<SearchMatch> matches = new ArrayList<>();
            int totalMatched = 0;
            boolean truncated = false;
            // z145: the files JDT's engine failed on; their uses are not in the matches, so the answer names them.
            List<String> skippedFiles = new ArrayList<>();
            for (IJavaElement target : targets) {
                org.jawata.core.search.ReferenceSearch perTarget = service.getSearchService()
                    .searchReferences(target,
                        org.eclipse.jdt.core.search.IJavaSearchConstants.REFERENCES, maxResults);
                matches.addAll(perTarget.matches());
                totalMatched += perTarget.totalMatched();
                truncated |= perTarget.truncated();
                skippedFiles.addAll(perTarget.skippedFiles());
            }

            // Convert matches to reference info
            List<Map<String, Object>> references = new ArrayList<>();
            for (SearchMatch match : matches) {
                Map<String, Object> refInfo = createReferenceInfo(match, service);
                if (refInfo != null) {
                    references.add(refInfo);
                }
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("symbol", element.getElementName());
            data.put("symbolKind", getElementKind(element));

            // Add containing type info
            if (element instanceof IMethod method && method.getDeclaringType() != null) {
                data.put("containingType", method.getDeclaringType().getElementName());
            } else if (element instanceof IField field && field.getDeclaringType() != null) {
                data.put("containingType", field.getDeclaringType().getElementName());
            }

            data.put("lineBase", 0);

            // THE TRUE TOTAL, in both fields. Measured before this change: a
            // 28-reference symbol asked with maxResults=2 answered
            // `totalReferences: 2` AND `meta.totalCount: 2` — the page size
            // reported as the population, twice, with `truncated: true` sitting
            // beside it. A caller sizing a refactoring off either number sizes
            // it off the cap it happened to pass.
            //
            // `returnedCount` stays the page. `find_quality_issue` is the model:
            // count is the population, returnedCount is what came back.
            data.put("totalReferences", totalMatched);
            data.put("returnedReferences", references.size());
            // mcp#46 — the DENOMINATOR, so a zero is trustworthy. The degradation stamp's
            // rule 1: a count is never bare, it states what was examined to produce it.
            // Present only when the address named more than one element, because on the
            // ordinary single-target call it would be noise.
            if (targets.size() > 1) {
                data.put("overloadsSearched", targets.size());
            }
            data.put("references",
                org.jawata.mcp.tools.shared.FieldsProjection.project(references, fields));
            // z145: present only when the engine failed on a file, so a search that skipped nothing answers exactly as before.
            if (!skippedFiles.isEmpty()) {
                data.put("skippedFiles", skippedFiles);
                data.put("skippedNote", "The compiler library failed on " + skippedFiles.size()
                    + " file(s); their uses are not in this answer: "
                    + String.join(", ", skippedFiles.subList(0, Math.min(5, skippedFiles.size()))) + ".");
            }

            return ToolResponse.success(data, ResponseMeta.builder()
                .totalCount(totalMatched)
                .returnedCount(references.size())
                .truncated(truncated)
                .suggestedNextTools(List.of(
                    "go_to_definition to see the symbol definition",
                    "inspect(kind=type_hierarchy) for type symbols"
                ))
                .build());

        } catch (Exception e) {
            log.error("Error finding references: {}", e.getMessage(), e);
            return ToolResponse.internalError(e);
        }
    }

    private Map<String, Object> createReferenceInfo(SearchMatch match, IJdtService service) {
        try {
            Map<String, Object> info = new LinkedHashMap<>();

            // The compilation unit enclosing the match — the source of BOTH the
            // file path and the line/column, so they can never disagree.
            Object element = match.getElement();
            ICompilationUnit cu = element instanceof IJavaElement javaElement
                ? (ICompilationUnit) javaElement.getAncestor(IJavaElement.COMPILATION_UNIT)
                : null;

            // jawata-mcp#5: a TYPE reference's match.getResource() could resolve to
            // the JDT project CONTAINER (a directory) instead of the .java file,
            // yielding a "reference" with a cache-dir path and no line. Prefer the
            // compilation unit's own file; fall back to the match resource only
            // when there is no source CU.
            //
            // Sprint 28, second half of the same defect: the fallback ITSELF could hand
            // back that container directory, and the row then carried a path, no line, no
            // column, no context — and nothing saying the resolution had failed. A caller
            // (human or agent) reads a filePath and believes it. A failed lookup returned
            // as an ordinary result is this project's recorded deepest bug class, so the
            // fallback now accepts a FILE only, and a row that could not be resolved to
            // source says so in the response.
            IPath location = null;
            if (cu != null && cu.getResource() != null) {
                location = cu.getResource().getLocation();
            }
            if (location == null && match.getResource() instanceof org.eclipse.core.resources.IFile file) {
                location = file.getLocation();
            }
            if (location != null) {
                info.put("filePath", service.getPathUtils().formatPath(location.toOSString()));
            }

            if (cu != null) {
                int refLine = service.getLineNumber(cu, match.getOffset());
                int refColumn = service.getColumnNumber(cu, match.getOffset());
                info.put("line", refLine);
                info.put("column", refColumn);
                // 28h S16a: the end of the reference, so it is a span and not a point.
                org.jawata.mcp.java.JavaRanges.linesOf(cu).span(match.getOffset(), match.getLength()).putEndInto(info);

                // Get context line
                String context = service.getContextLine(cu, match.getOffset());
                if (!context.isEmpty()) {
                    info.put("context", context);
                }
            } else {
                // Sprint 28 (jawata-mcp#5): no compilation unit means no line, column or
                // context can exist for this match — so the row SAYS that instead of simply
                // omitting them. Silence about a failure reads as "this reference has no
                // line", which is a different and false claim. The match is still reported:
                // it is a real reference and dropping it would understate the count.
                info.put("resolved", false);
                info.put("unresolvedReason", location == null
                    ? "no source file for this match — the search hit a resource that is not a "
                        + "Java file (typically a binary or a synthesized project container); "
                        + "line, column and context do not exist for it"
                    : "no source compilation unit for this match — the path names the enclosing "
                        + "file but line, column and context could not be resolved");
            }

            // Reference kind based on match accuracy
            String refKind = getReferenceKind(match);
            info.put("referenceKind", refKind);

            return info;

        } catch (Exception e) {
            log.debug("Error creating reference info: {}", e.getMessage());
            return null;
        }
    }

    private String getReferenceKind(SearchMatch match) {
        // Use match accuracy and flags to determine reference kind
        if (match.isInsideDocComment()) {
            return "JAVADOC";
        }

        // Try to infer from the element
        Object element = match.getElement();
        if (element instanceof IMethod) {
            return "METHOD_INVOCATION";
        } else if (element instanceof IField) {
            return "FIELD_ACCESS";
        } else if (element instanceof IType) {
            return "TYPE_REFERENCE";
        }

        return "REFERENCE";
    }

    private String getElementKind(IJavaElement element) {
        return switch (element.getElementType()) {
            case IJavaElement.TYPE -> {
                if (element instanceof IType type) {
                    try {
                        if (type.isInterface()) yield "Interface";
                        if (type.isEnum()) yield "Enum";
                        if (type.isAnnotation()) yield "Annotation";
                    } catch (JavaModelException e) {
                        // Fall through
                    }
                }
                yield "Class";
            }
            case IJavaElement.METHOD -> "Method";
            case IJavaElement.FIELD -> "Field";
            case IJavaElement.LOCAL_VARIABLE -> "Variable";
            default -> "Unknown";
        };
    }
}
