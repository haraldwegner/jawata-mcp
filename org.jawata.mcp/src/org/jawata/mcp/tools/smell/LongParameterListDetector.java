package org.jawata.mcp.tools.smell;

import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.jawata.core.IJdtService;
import org.jawata.mcp.domain.Finding;

import java.util.List;

/**
 * Sprint 17 (Fowler) — <b>Long Parameter List</b>. Flags methods/constructors
 * with more than {@code threshold} parameters (default 4). Pointed refactoring:
 * <b>Introduce Parameter Object</b> (or Preserve Whole Object).
 */
public final class LongParameterListDetector extends AbstractAstDetector {

    public LongParameterListDetector() {
        super("long_parameter_list",
            "Long Parameter List — methods/constructors with more than `threshold` parameters "
                + "(default 4); points to Introduce Parameter Object.",
            4);
    }

    @Override
    protected void analyze(CompilationUnit ast, String filePath, IJdtService service,
                           int threshold, List<Finding> out) {
        ast.accept(new ASTVisitor() {
            @Override
            public boolean visit(MethodDeclaration node) {
                int count = 0;
                for (Object parameter : node.parameters()) {
                    if (!(parameter instanceof SingleVariableDeclaration declared)
                        || !FrameworkTypes.isInjected(declared)) {
                        count++;
                    }
                }
                if (count > threshold) {
                    int line = ast.getLineNumber(node.getStartPosition());
                    String name = node.getName().getIdentifier();
                    // The MESSAGE keeps the identifier, which is what reads; the SYMBOL is
                    // the qualified name, which is what a door can be pointed at.
                    out.add(new Finding(
                        "long_parameter_list", filePath, line, -1, "warning",
                        (node.isConstructor() ? "Constructor '" : "Method '") + name + "' has "
                            + count + " parameters (threshold " + threshold
                            + "). Consider Introduce Parameter Object.",
                        SmellAddress.qualifiedOr(org.jawata.mcp.tools.shared.SourceScan.symbolOf(
                            node.resolveBinding()), name)));
                }
                return true;
            }
        });
    }
}
