package org.jawata.mcp.java;

import com.fasterxml.jackson.databind.JsonNode;
import org.jawata.core.IJdtService;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.AbstractTool;
import org.jawata.mcp.tools.FindImplementationsTool;
import org.jawata.mcp.tools.FindMethodReferencesTool;
import org.jawata.mcp.tools.FindReferencesTool;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Java's reference search behind the neutral find_references: the three JDT delegates and the Java-only part of the old front door
 * (the unresolved-file check and the switch on kind). Not published; built only by {@code org.jawata.mcp.java.JavaSymbolNavigation}.
 */
public final class JavaReferencesDoor extends AbstractTool {

    private static final List<String> KINDS = List.of("references", "implementations", "method_references");

    private final FindReferencesTool references;
    private final FindImplementationsTool implementations;
    private final FindMethodReferencesTool methodReferences;

    public JavaReferencesDoor(Supplier<IJdtService> model) {
        super(model);
        this.references = new FindReferencesTool(model);
        this.implementations = new FindImplementationsTool(model);
        this.methodReferences = new FindMethodReferencesTool(model);
    }

    @Override
    public String getName() {
        return "find_references";
    }

    @Override
    public String getDescription() {
        return "Java's reference search behind find_references; not published as a tool of its own.";
    }

    @Override
    public Map<String, Object> getInputSchema() {
        return Map.of("type", "object");
    }

    @Override
    protected ToolResponse executeWithService(IJdtService service, JsonNode arguments) {
        String kind = getStringParam(arguments, "kind");
        // A file no loaded project holds is said so once for every kind, the symbol form excepted: the kinds below would each say the position does
        // not resolve (the post-release audit found implementations and method_references answering that way).
        // after the kind is known to be one of ours: an unknown kind is a parameter error first, whatever file it carries
        ToolResponse unresolved = KINDS.contains(kind) ? org.jawata.mcp.tools.shared.UnresolvedFile.ofTheFileNamed(service, arguments) : null;
        if (unresolved != null) {
            return unresolved;
        }
        return switch (kind) {
            case "references"        -> references.execute(arguments);
            case "implementations"   -> implementations.execute(arguments);
            case "method_references" -> methodReferences.execute(arguments);
            default -> ToolResponse.invalidParameter("kind",
                "Unknown kind '" + kind + "'. Allowed: " + KINDS);
        };
    }
}
