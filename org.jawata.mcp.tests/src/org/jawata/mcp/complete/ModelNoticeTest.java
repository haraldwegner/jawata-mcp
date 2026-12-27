package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The licence notice of the word-completion model. It is read through the class path only, the same
 * way as the word list's notice, so the check is the same on every machine.
 */
class ModelNoticeTest {

    private static final String RESOURCE = "/complete/NOTICE-model.txt";

    private static List<String> notice() throws IOException {
        try (InputStream in = ModelNoticeTest.class.getResourceAsStream(RESOURCE)) {
            assertNotNull(in, "the model notice resource is missing from the class path: " + RESOURCE);
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            List<String> lines = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
            return lines;
        }
    }

    @Test
    void the_model_notice_resource_is_on_the_class_path() throws IOException {
        assertNotNull(notice());
    }

    @Test
    void the_model_notice_carries_the_apache_license_text_version_2_0() throws IOException {
        String text = String.join("\n", notice());
        assertTrue(text.contains("Apache License"), "no Apache License line");
        assertTrue(text.contains("Version 2.0, January 2004"), "no Apache License Version 2.0 header");
    }

    @Test
    void the_model_notice_names_only_the_built_in_model() throws IOException {
        String text = String.join("\n", notice());
        assertTrue(text.contains("distilgpt2"), "distilgpt2 is not named");
        assertTrue(text.contains("Apache 2.0"), "the Apache 2.0 licence line is not named");
        assertTrue(!text.contains("SmolLM2"), "SmolLM2 is still named");
        assertTrue(!text.contains("Candidate"), "a candidate model is still named");
    }

    @Test
    void the_model_notice_opens_with_its_title_line() throws IOException {
        List<String> lines = notice();
        assertEquals("The word-completion model", lines.get(0));
    }
}
