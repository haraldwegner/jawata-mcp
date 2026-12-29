package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.jawata.core.IJdtService;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Step 3.1b: the project names the completion door offers are the names of the loaded project's own source (types, methods and
 * fields), never a library name; a model that is not there or cannot search gives no names and no error.
 */
class CompletionDoorNamesTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /**
     * C2 (D6): plain English words are candidates; with his counts and the names empty, a prefix only the English list
     * covers ("ac" after "This is ") is offered its English word, "accept".
     */
    @Test
    void anEnglishWordIsOfferedWhenHisCountsAndTheNamesDoNotCoverIt() {
        CompletionDoor door = new CompletionDoor(null, null);
        com.fasterxml.jackson.databind.node.ObjectNode params = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        params.put("before", "This is ac");
        params.put("typed", "This is ac");
        params.put("requestId", 1);
        params.put("stream", false);
        com.fasterxml.jackson.databind.JsonNode result =
                (com.fasterxml.jackson.databind.JsonNode) door.answer(1, params, Channel.HOST).getResult();
        List<String> candidates = new ArrayList<>();
        result.path("candidates").forEach(c -> candidates.add(c.asText()));
        assertTrue(candidates.contains("accept"), "the English word is offered: " + candidates);
    }

    private static List<String> listed(Supplier<Iterable<String>> names) {
        List<String> out = new ArrayList<>();
        names.get().forEach(out::add);
        return out;
    }

    @Test
    @DisplayName("the names of the loaded project's own source include its type and no JDK library name")
    void ownSourceNamesWithoutLibraryNames() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");

        List<String> names = listed(JavaProvider.namesOf(() -> service));

        assertTrue(names.contains("RefactoringTarget"), "the project's own type is among the names: " + names);
        assertFalse(names.contains("String"), "a library name was offered");
    }

    @Test
    @DisplayName("a model supplier that answers null gives an empty list")
    void aMissingModelGivesNoNames() {
        assertEquals(List.of(), listed(JavaProvider.namesOf(() -> null)));
    }

    @Test
    @DisplayName("a service whose search throws gives an empty list, not an error")
    void aServiceThatCannotSearchGivesNoNames() {
        IJdtService broken = (IJdtService) Proxy.newProxyInstance(IJdtService.class.getClassLoader(), new Class<?>[] {IJdtService.class},
            (proxy, method, args) -> {
                throw new IllegalStateException("the search is down");
            });

        assertEquals(List.of(), listed(JavaProvider.namesOf(() -> broken)));
    }
}
