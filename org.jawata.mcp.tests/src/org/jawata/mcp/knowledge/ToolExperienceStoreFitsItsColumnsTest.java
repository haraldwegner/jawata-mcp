package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.jawata.mcp.learn.ToolExperience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolExperienceStoreFitsItsColumnsTest {

    private static final String LONG_PROJECT_PATH = "/Users/someone/projects/scratch-copies/"
        + "a-deliberately-long-directory-name/macrozheng-mall-working-copy/mall-admin-module";

    private H2ExperienceStore store;
    private ToolExperienceStore experiences;

    @BeforeEach
    void setUp() throws Exception {
        store = H2ExperienceStore.openMemory();
        experiences = new ToolExperienceStore(store);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
    }

    @Test
    @DisplayName("an experience whose provenance and bounded fields exceed their columns is stored, not dropped")
    void anOverWideExperienceIsStillStored() {
        assertEquals(true, LONG_PROJECT_PATH.length() > LearnerEventStore.PROJECT_ID_WIDTH,
            "the fixture exceeds the column; shorter would measure nothing");
        store.setProvenance(LONG_PROJECT_PATH, LONG_PROJECT_PATH);

        experiences.append(new ToolExperience("s".repeat(100), "x".repeat(2000),
            "script:" + LONG_PROJECT_PATH, "o".repeat(40), "{}"));

        assertAll(
            () -> assertEquals(1L, experiences.count(), "one experience appended, one row stored"),
            () -> assertEquals(0L, experiences.failedWrites(), "and no write was dropped"));
    }
}
