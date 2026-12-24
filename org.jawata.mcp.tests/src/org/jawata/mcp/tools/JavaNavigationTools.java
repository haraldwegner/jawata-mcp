package org.jawata.mcp.tools;

import java.util.function.Supplier;

import org.jawata.core.IJdtService;
import org.jawata.mcp.java.JavaSymbolNavigation;

/** Test-source helpers that give the neutral navigation tools Java's navigation, for the tests that exercise Java. */
public final class JavaNavigationTools {

    private JavaNavigationTools() {
    }

    /** Symbol search with Java's navigation behind the neutral tool. */
    public static SearchSymbolsTool search(Supplier<IJdtService> model) {
        return new SearchSymbolsTool(model, (file, key) -> java.util.List.of(new JavaSymbolNavigation(model)));
    }

    /** Find-references with Java's navigation behind the neutral tool. */
    public static FindRefsTool refs(Supplier<IJdtService> model) {
        return new FindRefsTool(model, (file, key) -> java.util.List.of(new JavaSymbolNavigation(model)));
    }
}
