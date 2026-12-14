package org.jawata.mcp.tools;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/**
 * Whether a full name a brief's instruction acts on is there, asked of the compiler through the engine's own {@code inspect} tool
 * (28h-bugfixes 2e W14, D13 item 6). A type is there when {@code inspect(kind=type_members)} answers for it; a member
 * ({@code pkg.Type#member}) when the type declares it or a type above it does, since an instruction may name an inherited member through
 * the type it is used on.
 *
 * <p>It says "not there" only on the compiler's own word. Where the engine has no {@code inspect} tool, no project is loaded, or a type above
 * cannot be read, it says nothing, and the name is left to the hire.</p>
 */
final class CompilerNames {

    /** How many types above one are read for an inherited member before the question is left open. */
    private static final int MOST_TYPES_ABOVE = 40;

    private CompilerNames() {
    }

    /**
     * The question "why is this full name not there", for the brief check: empty when the name is there and when the compiler cannot say.
     *
     * @param tools  the engine's tools, or null when the engine was made without any
     * @param caller the caller the question is asked as; with none it is asked as the engine itself
     */
    static Function<String, Optional<String>> missingBy(ToolRegistry tools, Optional<CallerIdentity> caller) {
        return name -> tools == null || tools.getTool("inspect").isEmpty() ? Optional.empty()
            : whyMissing(tools, caller.orElse(CallerIdentity.IN_PROCESS), name);
    }

    private static Optional<String> whyMissing(ToolRegistry tools, CallerIdentity caller, String name) {
        int hash = name.indexOf('#');
        String type = hash < 0 ? name : name.substring(0, hash);
        String member = hash < 0 ? "" : name.substring(hash + 1).replaceAll("\\(.*$", "").strip();
        ToolResponse declared = asked(tools, caller, "type_members", type);
        if (declared == null) {
            return Optional.empty();
        }
        if (!declared.isSuccess()) {
            String code = declared.getError() == null ? "" : String.valueOf(declared.getError().getCode());
            return Set.of("SYMBOL_NOT_FOUND", "SYMBOL_RELOCATED").contains(code)
                ? Optional.of("the compiler finds no type " + type + " (" + declared.getError().getMessage() + ")") : Optional.empty();
        }
        if (member.isEmpty() || declares(declared, member)) {
            return Optional.empty();
        }
        // not declared by the type itself: a type above it may declare it. A type above that cannot be read leaves the question open.
        Optional<List<String>> directlyAbove = typesAbove(tools, caller, type);
        if (directlyAbove.isEmpty()) {
            return Optional.empty();
        }
        Deque<String> above = new ArrayDeque<>(directlyAbove.get());
        Set<String> read = new HashSet<>(Set.of(type));
        while (!above.isEmpty()) {
            String next = above.poll();
            if (!read.add(next)) {
                continue;
            }
            if (read.size() > MOST_TYPES_ABOVE) {
                return Optional.empty();
            }
            ToolResponse inherited = asked(tools, caller, "type_members", next);
            Optional<List<String>> further = typesAbove(tools, caller, next);
            if (inherited == null || !inherited.isSuccess() || further.isEmpty()) {
                return Optional.empty();
            }
            if (declares(inherited, member)) {
                return Optional.empty();
            }
            above.addAll(further.get());
        }
        return Optional.of("the type " + type + " has no member named " + member + ", and no type above it has one");
    }

    private static ToolResponse asked(ToolRegistry tools, CallerIdentity caller, String kind, String type) {
        try {
            return tools.callTool("inspect", JsonNodeFactory.instance.objectNode().put("kind", kind).put("typeName", type), caller);
        } catch (Exception failed) {
            return null;
        }
    }

    /** Whether the answer of {@code type_members} lists a method, a field or a nested type of this name. */
    private static boolean declares(ToolResponse members, String member) {
        if (!(members.getData() instanceof Map<?, ?> data)) {
            return true;
        }
        for (String kind : List.of("methods", "fields", "nestedTypes")) {
            if (data.get(kind) instanceof List<?> rows) {
                for (Object row : rows) {
                    if (row instanceof Map<?, ?> one && member.equals(String.valueOf(one.get("name")))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * The full names of the classes and interfaces above a type, as {@code type_hierarchy} lists them, without Object; empty (no answer) when
     * the hierarchy cannot be read.
     */
    private static Optional<List<String>> typesAbove(ToolRegistry tools, CallerIdentity caller, String type) {
        ToolResponse hierarchy = asked(tools, caller, "type_hierarchy", type);
        if (hierarchy == null || !hierarchy.isSuccess() || !(hierarchy.getData() instanceof Map<?, ?> data)) {
            return Optional.empty();
        }
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (String kind : List.of("superclasses", "interfaces")) {
            if (data.get(kind) instanceof List<?> rows) {
                for (Object row : rows) {
                    if (row instanceof Map<?, ?> one && one.get("qualifiedName") != null && !"java.lang.Object".equals(one.get("qualifiedName"))) {
                        names.add(String.valueOf(one.get("qualifiedName")));
                    }
                }
            }
        }
        return Optional.of(names);
    }
}
