package org.jawata.mcp.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AnonymousClassDeclaration;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.EnhancedForStatement;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.SwitchStatement;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.jawata.core.IJdtService;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.lombok.LombokDetector;
import org.jawata.mcp.tools.shared.SourceScan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Sprint 15 — modernization sweeps. Find-only (read-only) detector that scans
 * the workspace for code that could adopt a newer Java idiom, returning ranked
 * candidates with location + an "after" sketch. Parametric (`kind`) in the
 * style of {@code find_pattern_usages} / {@code find_quality_issue} so the six
 * sweeps cost ONE tool against the client tool-cap, not six.
 *
 * <p>Candidates are heuristic suggestions, never guarantees — the apply side is
 * the existing refactoring tools (e.g. {@code refactor_to_pattern kind=replace_pattern_with_idiom}) or
 * a future orchestration step. Detection deliberately errs toward surfacing a
 * candidate the human/agent can judge, not toward silent certainty.</p>
 */
public class FindModernizationTool extends AbstractTool {

    /** This tool only searches or reads (28i finding 15): its answer names what it searched. */
    @Override
    public boolean stampsWhatItSearched(com.fasterxml.jackson.databind.JsonNode arguments) {
        return true;
    }

    private static final Logger log = LoggerFactory.getLogger(FindModernizationTool.class);

    // a List, not Set.of: the published enum keeps this order on every start (Set.of iterates in a per-process order; 28k C0)
    static final List<String> KINDS = List.of(
        "anon_to_lambda", "switch_to_pattern", "loop_to_stream",   // batch 1 (B3)
        "optional", "class_to_record", "sealed",                   // batch 2 (B4)
        "lombok_to_record", "delombok");                           // Lombok removal (B5b)

    public FindModernizationTool(Supplier<IJdtService> serviceSupplier) {
        super(serviceSupplier);
    }

    @Override
    public String getName() {
        return "find_modernization";
    }

    @Override
    public String getDescription() {
        return """
            Find code that could use a newer Java idiom (read-only; apply with a refactoring tool).

            USAGE: find_modernization(kind="<kind>"; maxResults, default 200)
            - anon_to_lambda: anonymous functional classes (refactor_to_pattern kind=replace_pattern_with_idiom).
            - switch_to_pattern: switch statements that could be switch expressions/patterns.
            - loop_to_stream: accumulating for-each loops.
            - optional: methods returning null.
            - class_to_record: data classes (data kind=class_to_record).
            - sealed: abstract bases with a possibly closed subclass set.
            - lombok_to_record: @Data/@Value data carriers.
            - delombok: any Lombok use.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> kind = new LinkedHashMap<>();
        kind.put("type", "string");
        kind.put("enum", KINDS);
        kind.put("description", "Which modernization to scan for. See the tool description.");
        properties.put("kind", kind);
        Map<String, Object> maxResults = new LinkedHashMap<>();
        maxResults.put("type", "integer");
        maxResults.put("description", "Cap on candidates returned (default 200).");
        properties.put("maxResults", maxResults);
        schema.put("properties", properties);
        schema.put("required", List.of("kind"));
        return withProjectKey(schema);
    }

    @Override
    protected ToolResponse executeWithService(IJdtService service, JsonNode arguments) {
        String kind = getStringParam(arguments, "kind");
        if (kind == null || kind.isBlank()) {
            return ToolResponse.invalidParameter("kind", "kind is required; one of " + KINDS);
        }
        if (!KINDS.contains(kind)) {
            return ToolResponse.invalidParameter("kind",
                "Unknown kind '" + kind + "'. Allowed: " + KINDS);
        }
        int maxResults = getIntParam(arguments, "maxResults", 200);

        List<Map<String, Object>> candidates = new ArrayList<>();
        SourceScan scan = SourceScan.of(service.getAllJavaFiles());
        try {
            for (Path filePath : scan.files()) {
                if (candidates.size() >= maxResults) {
                    break;
                }
                ICompilationUnit cu = scan.resolve(service, filePath);
                if (cu == null) {
                    continue;   // RECORDED, not swallowed — see SourceScan
                }
                CompilationUnit ast = scan.parse(cu, filePath, true);
                if (ast == null) {
                    continue;
                }
                scan.examined();
                String rel = service.getPathUtils().formatPath(filePath);
                collect(kind, ast, rel, candidates, maxResults);
            }
        } catch (Exception e) {
            log.error("find_modernization({}) failed: {}", kind, e.getMessage(), e);
            return ToolResponse.internalError(e);
        }

        // "Nothing to modernize" is only sayable if we managed to read the code.
        Optional<ToolResponse> blind = scan.refuseIfBlind(kind + " candidates");
        if (blind.isPresent()) {
            return blind.get();
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("operation", "find_modernization");
        data.put("kind", kind);
        data.put("candidateCount", candidates.size());
        data.put("candidates", candidates);
        data.putAll(scan.describe());
        return ToolResponse.success(data, ResponseMeta.builder()
            .steering(scan.steering(candidates.size(), kind + " candidates"))
            .suggestedNextTools(List.of(
                "refactor_to_pattern kind=replace_pattern_with_idiom / the matching refactoring tool to apply a candidate",
                "analyze(kind=type) to inspect a candidate's enclosing type"))
            .build());
    }

    private void collect(String kind, CompilationUnit ast, String rel,
                         List<Map<String, Object>> out, int max) {
        switch (kind) {
            case "anon_to_lambda" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(ClassInstanceCreation node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    AnonymousClassDeclaration anon = node.getAnonymousClassDeclaration();
                    if (anon == null) {
                        return true;
                    }
                    // Exactly one body member, and it's a method → SAM shape.
                    List<?> body = anon.bodyDeclarations();
                    if (body.size() != 1 || !(body.get(0) instanceof MethodDeclaration)) {
                        return true;
                    }
                    // Prefer a binding check: the created type must be an interface
                    // (functional). When bindings are unavailable, still surface it
                    // as a candidate (the single-method shape is the strong signal).
                    ITypeBinding tb = node.getType().resolveBinding();
                    boolean ifaceOrUnknown = (tb == null) || tb.isInterface();
                    if (!ifaceOrUnknown) {
                        return true;
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        "anonymous " + node.getType().toString(),
                        "replace with a lambda (refactor_to_pattern kind=replace_pattern_with_idiom)");
                    return true;
                }
            });
            case "switch_to_pattern" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(SwitchStatement node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        "switch (" + node.getExpression().toString() + ")",
                        "consider a switch expression / pattern-matching switch (Java 21)");
                    return true;
                }
            });
            case "loop_to_stream" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(EnhancedForStatement node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    // Accumulation shape: body mentions a collection mutator
                    // (.add(/.put() — the common map/filter/collect tell.
                    String bodySrc = node.getBody().toString();
                    if (!bodySrc.contains(".add(") && !bodySrc.contains(".put(")) {
                        return true;
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        "for (" + node.getParameter().toString() + " : "
                            + node.getExpression().toString() + ")",
                        "consider a Stream map/filter/collect pipeline");
                    return true;
                }
            });
            case "optional" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(MethodDeclaration node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    Type rt = node.getReturnType2();
                    if (rt == null || rt.isPrimitiveType()) {
                        return true; // void / primitive → not an Optional candidate
                    }
                    String body = node.getBody() == null ? "" : node.getBody().toString();
                    if (!body.contains("return null")) {
                        return true;
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        node.getName().getIdentifier() + "(...) returns " + rt + " incl. null",
                        "consider Optional<" + rt + "> + map/orElse instead of returning null");
                    return true;
                }
            });
            case "class_to_record" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(TypeDeclaration node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    if (node.isInterface() || Modifier.isAbstract(node.getModifiers())
                            || node.getSuperclassType() != null) {
                        return true; // records can't extend; skip abstract/interfaces
                    }
                    FieldDeclaration[] fields = node.getFields();
                    if (fields.length == 0) {
                        return true;
                    }
                    // Data-only: every method is a constructor, a no-arg accessor, or
                    // equals/hashCode/toString. Any other method = real behaviour.
                    boolean dataOnly = true;
                    for (MethodDeclaration m : node.getMethods()) {
                        if (m.isConstructor()) {
                            continue;
                        }
                        String n = m.getName().getIdentifier();
                        int p = m.parameters().size();
                        boolean accessor = (n.startsWith("get") || n.startsWith("is")) && p == 0;
                        boolean objectMethod = (n.equals("equals") && p == 1)
                            || (n.equals("hashCode") && p == 0)
                            || (n.equals("toString") && p == 0);
                        if (!accessor && !objectMethod) {
                            dataOnly = false;
                            break;
                        }
                    }
                    if (!dataOnly) {
                        return true;
                    }
                    // 28h z150: the candidate names the class ITSELF and says whether its values can change. The tool that makes
                    // it a record (data kind=class_to_record) is pointed at a class and not at a file, and a record cannot hold a
                    // field somebody may write. With no method but constructors and accessors, a field can only be written from
                    // outside, and only when it is neither final nor private.
                    List<String> writable = new ArrayList<>();
                    for (FieldDeclaration field : fields) {
                        int modifiers = field.getModifiers();
                        if (!Modifier.isStatic(modifiers) && !Modifier.isFinal(modifiers) && !Modifier.isPrivate(modifiers)) {
                            for (Object fragment : field.fragments()) {
                                writable.add(((VariableDeclarationFragment) fragment).getName().getIdentifier());
                            }
                        }
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        "class " + node.getName().getIdentifier(),
                        writable.isEmpty()
                            ? "consider a record (immutable accessors + equals/hashCode/toString for free): data kind=class_to_record"
                            : "no record yet: its fields " + writable + " can be written from outside (not final, not private)."
                                + " Make them final or private first");
                    Map<String, Object> candidate = out.get(out.size() - 1);
                    candidate.put("typeName", qualifiedNameOf(node));
                    candidate.put("writableFields", writable);
                    return true;
                }
            });
            case "sealed" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(TypeDeclaration node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    // Focus on abstract classes (interfaces are far noisier).
                    if (node.isInterface() || !Modifier.isAbstract(node.getModifiers())) {
                        return true;
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        "abstract class " + node.getName().getIdentifier(),
                        "consider 'sealed' + 'permits' if the subclass set is closed (Java 17)");
                    return true;
                }
            });
            case "lombok_to_record" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(TypeDeclaration node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    if (node.isInterface() || node.getSuperclassType() != null
                            || !LombokDetector.isDataCarrier(node)) {
                        return true; // records can't extend; need @Data/@Value
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        "@Data/@Value class " + node.getName().getIdentifier(),
                        "drop Lombok for a native record (accessors + equals/hashCode/toString for free)");
                    return true;
                }
            });
            case "delombok" -> ast.accept(new ASTVisitor() {
                @Override
                public boolean visit(TypeDeclaration node) {
                    if (out.size() >= max) {
                        return false;
                    }
                    List<String> anns = LombokDetector.lombokAnnotations(node);
                    if (anns.isEmpty()) {
                        return true;
                    }
                    add(out, rel, ast.getLineNumber(node.getStartPosition()),
                        node.getName().getIdentifier() + " uses Lombok " + anns,
                        "delombok: materialize generated members and remove the Lombok dependency");
                    return true;
                }
            });
            default -> { /* validated earlier */ }
        }
    }

    /**
     * The name a tool can be pointed at: package, enclosing types and the type, as the compiler binds it. Null where the compiler
     * gives none (a class declared inside a method), so the caller falls back to the file rather than to a name nothing resolves.
     */
    private static String qualifiedNameOf(TypeDeclaration node) {
        ITypeBinding binding = node.resolveBinding();
        String name = binding == null ? null : binding.getQualifiedName();
        return name == null || name.isBlank() ? null : name;
    }

    private static void add(List<Map<String, Object>> out, String rel, int line,
                            String snippet, String suggestion) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("filePath", rel);
        c.put("line", line);
        c.put("snippet", snippet);
        c.put("suggestion", suggestion);
        out.add(c);
    }
}
