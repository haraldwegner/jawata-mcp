package org.jawata.resident;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExtension;
import org.eclipse.core.runtime.Platform;
import org.junit.jupiter.api.Test;

/**
 * Slice Q1, E1-f: the one-shot compaction is its own Equinox application. The id {@code org.jawata.mcp.compactStore} resolves in
 * the extension registry to {@code CompactStoreApplication}, and the id of the serving application is still
 * {@code org.jawata.mcp.application} with {@code JawataApplication}. The class is named by text, so this test needs no
 * dependence of the engine bundle on the resident bundle.
 */
class CompactStoreApplicationRegistrationTest {

    private static final String POINT = "org.eclipse.core.runtime.applications";

    /** The class named by the {@code run} element of the application extension with this id. */
    private static String classOf(String applicationId) {
        IExtension extension = Platform.getExtensionRegistry().getExtension(POINT, applicationId);
        assertNotNull(extension, "no application extension with the id " + applicationId);
        IConfigurationElement application = extension.getConfigurationElements()[0];
        IConfigurationElement run = application.getChildren("run")[0];
        return run.getAttribute("class");
    }

    @Test
    void theCompactStoreIdResolvesToCompactStoreApplication() {
        assertEquals("org.jawata.resident.CompactStoreApplication", classOf("org.jawata.mcp.compactStore"));
    }

    @Test
    void theServingApplicationKeepsItsIdAndClass() {
        assertEquals("org.jawata.resident.JawataApplication", classOf("org.jawata.mcp.application"));
    }
}
