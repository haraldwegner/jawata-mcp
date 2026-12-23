package org.jawata.mcp.tests.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

class PackageFenceTest {

    private static byte[] bytesOf(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void a_foreign_jawata_name_under_the_embed_rule_is_reported_and_an_embed_name_is_not() {
        PackageFence fence = new PackageFence("org/jawata/", List.of("org/jawata/mcp/embed/"));
        List<String> foreign = fence.foreignReferences(bytesOf("org/jawata/mcp/knowledge/ExperienceStore"));
        assertTrue(foreign.contains("org/jawata/mcp/knowledge/ExperienceStore"),
            "a store reference must be reported, got " + foreign);
        List<String> own = fence.foreignReferences(bytesOf("org/jawata/mcp/embed/MatMul"));
        assertFalse(own.contains("org/jawata/mcp/embed/MatMul"), "an embed name must not be reported, got " + own);
    }

    @Test
    void under_the_embed_rule_java_and_the_vector_api_are_not_judged() {
        PackageFence fence = new PackageFence("org/jawata/", List.of("org/jawata/mcp/embed/"));
        assertTrue(fence.foreignReferences(bytesOf("java/util/List")).isEmpty(), "java/ names must not be judged");
        assertTrue(fence.foreignReferences(bytesOf("jdk/incubator/vector/Vector")).isEmpty(),
            "jdk/incubator/vector names must not be judged");
    }

    @Test
    void with_no_policed_prefix_a_name_outside_the_allowed_prefixes_is_reported_and_allowed_ones_are_not() {
        PackageFence fence = new PackageFence("", List.of("java/", "org/jawata/catalogue/"));
        assertTrue(fence.foreignReferences(bytesOf("jdk/incubator/vector/Vector"))
                .contains("jdk/incubator/vector/Vector"), "the vector name must be reported");
        assertTrue(fence.foreignReferences(bytesOf("java/util/List")).isEmpty(), "java/ must be allowed");
        assertTrue(fence.foreignReferences(bytesOf("org/jawata/catalogue/Catalogue")).isEmpty(),
            "the catalogue's own name must be allowed");
    }

    @Test
    void a_descriptor_yields_its_bare_internal_name_among_all_references() {
        PackageFence fence = new PackageFence("", List.of());
        List<String> pool = fence.allReferences(bytesOf("(Ljava/util/List;ILorg/jawata/mcp/x/Y;)V"));
        assertTrue(pool.contains("org/jawata/mcp/x/Y"), "the descriptor must yield org/jawata/mcp/x/Y, got " + pool);
    }

    @Test
    void a_token_with_a_length_byte_glued_in_front_is_still_reported_under_the_policed_prefix() {
        PackageFence fence = new PackageFence("org/jawata/", List.of("org/jawata/mcp/embed/"));
        List<String> foreign = fence.foreignReferences(bytesOf("\u0001org/jawata/mcp/x/Y"));
        assertTrue(foreign.contains("org/jawata/mcp/x/Y"),
            "a length byte in front must not hide the name, got " + foreign);
    }

    @Test
    void foreign_references_of_drops_the_own_name_and_its_nested_names_but_keeps_another_foreign_name() {
        PackageFence fence = new PackageFence("", List.of("java/"));
        String bytes = "org/jawata/mcp/x/Own org/jawata/mcp/x/Own$Inner org/jawata/mcp/x/Other";
        List<String> found = fence.foreignReferencesOf(bytesOf(bytes), "org/jawata/mcp/x/Own");
        assertEquals(List.of("org/jawata/mcp/x/Other"), found, "only the other foreign name must remain");
    }

    @Test
    void a_name_occurring_twice_is_reported_once_in_first_occurrence_order() {
        PackageFence fence = new PackageFence("", List.of());
        String bytes = "org/jawata/mcp/a/A org/jawata/mcp/a/B org/jawata/mcp/a/A";
        assertEquals(List.of("org/jawata/mcp/a/A", "org/jawata/mcp/a/B"),
            fence.foreignReferences(bytesOf(bytes)), "each name once, first-occurrence order");
    }
}
