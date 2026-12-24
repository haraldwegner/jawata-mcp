package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The router forwards every attribute of a wrapped Tool, and with nothing wrapped it answers as a C++ rename does.
 */
class RenameSymbolRouterTest {

    /**
     * A Tool whose default attributes answer the negation of the interface's defaults when inverted, and the defaults otherwise.
     * Abstract members answer fixed values: getName is the router's own name, languages is one language.
     */
    private static Tool proxy(boolean inverted) {
        InvocationHandler handler = (self, method, args) -> {
            switch (method.getName()) {
                case "toString":
                    return "tool";
                case "hashCode":
                    return 0;
                case "equals":
                    return self == args[0];
                case "getName":
                    return "rename_symbol";
                case "getDescription":
                    return "description";
                case "getInputSchema":
                    return Map.of("type", "object");
                case "languages":
                    return inverted ? Set.of("cpp") : InvocationHandler.invokeDefault(self, method, args);
                case "execute":
                    return null;
                default:
                    break;
            }
            if (method.isDefault()) {
                Object value = inverted ? method.invoke(proxy(false), args) : InvocationHandler.invokeDefault(self, method, args);
                return inverted && value instanceof Boolean flag ? !flag : value;
            }
            throw new UnsupportedOperationException(method.getName());
        };
        return (Tool) Proxy.newProxyInstance(Tool.class.getClassLoader(), new Class<?>[] {Tool.class}, handler);
    }

    @Test
    void theRouterForwardsEveryZeroArgumentAttributeOfTheWrappedTool() throws Exception {
        Tool bare = proxy(false);
        Tool standIn = proxy(true);
        RenameSymbolRouter router = new RenameSymbolRouter(standIn, null, null);
        List<String> examined = new ArrayList<>();
        List<String> notDifferent = new ArrayList<>();
        List<String> unforwarded = new ArrayList<>();
        for (Method method : Tool.class.getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 0 || method.getName().equals("execute")) {
                continue;
            }
            examined.add(method.getName());
            Object expected = method.invoke(standIn);
            if (method.isDefault() && method.getReturnType() == boolean.class && expected.equals(method.invoke(bare))) {
                notDifferent.add(method.getName());
            }
            if (!expected.equals(method.invoke(router))) {
                unforwarded.add(method.getName());
            }
        }
        assertFalse(examined.isEmpty(), "the loop visited no attribute of the wrapped tool");
        assertTrue(notDifferent.isEmpty(), "the stand-in must differ from the default of " + notDifferent);
        assertTrue(unforwarded.isEmpty(), "the router does not forward: " + unforwarded);
    }

    @Test
    void theRouterForwardsStampsWhatItSearchedWithItsArgument() throws Exception {
        Tool bare = proxy(false);
        Tool standIn = proxy(true);
        RenameSymbolRouter router = new RenameSymbolRouter(standIn, null, null);
        Method stamps = Tool.class.getMethod("stampsWhatItSearched", JsonNode.class);
        JsonNode arguments = new ObjectMapper().createObjectNode();
        Object expected = stamps.invoke(standIn, arguments);
        assertNotEquals(stamps.invoke(bare, arguments), expected, "the stand-in must differ from the default");
        assertEquals(expected, stamps.invoke(router, arguments), "the router forwards stampsWhatItSearched");
    }

    @Test
    void aRouterWrappingNothingAnswersAsACppRenameDoes() {
        RenameSymbolRouter router = new RenameSymbolRouter(null, null, null);
        assertFalse(router.isMechanical());
        assertFalse(router.isRevertible());
        assertTrue(router.requiresProject());
        assertFalse(router.answersAboutJava());
        Map<String, Object> schema = router.getInputSchema();
        assertEquals(Set.of("edits", "filePath", "line", "column", "newName", "symbol", "auto_apply", "projectKey"),
            ((Map<?, ?>) schema.get("properties")).keySet());
    }

    @Test
    void theLanguagesAreTheWrappedToolsUnitedWithTheRenamingLanguages() {
        Tool javaTool = languagesOnly(Set.of("java"));
        RenameRouting bothLanguages = new RenameRouting(null, null, () -> List.of("java", "cpp"));
        RenameRouting javaOnly = new RenameRouting(null, null, () -> List.of("java"));
        assertEquals(Set.of("java", "cpp"), new RenameSymbolRouter(javaTool, bothLanguages, null).languages(),
            "the router answers the wrapped tool's languages united with the renaming languages");
        assertEquals(Set.of("java"), new RenameSymbolRouter(javaTool, javaOnly, null).languages());
        assertEquals(Set.of(), new RenameSymbolRouter(null, bothLanguages, null).languages());
    }

    /** A Tool that answers only its languages; every other member throws. */
    private static Tool languagesOnly(Set<String> languages) {
        InvocationHandler handler = (self, method, args) -> switch (method.getName()) {
            case "languages" -> languages;
            case "toString" -> "tool";
            case "hashCode" -> 0;
            case "equals" -> self == args[0];
            default -> throw new UnsupportedOperationException(method.getName());
        };
        return (Tool) Proxy.newProxyInstance(Tool.class.getClassLoader(), new Class<?>[] {Tool.class}, handler);
    }
}
