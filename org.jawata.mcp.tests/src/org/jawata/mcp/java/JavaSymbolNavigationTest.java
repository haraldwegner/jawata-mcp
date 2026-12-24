package org.jawata.mcp.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.SymbolQuery;
import org.junit.jupiter.api.Test;

/** Java's navigation while no model is loaded: bound, and answering empty rather than failing. */
class JavaSymbolNavigationTest {

    private static final ProviderContext CONTEXT = new ProviderContext() {
        @Override
        public Reconciler reconciler() {
            return null;
        }

        @Override
        public WorkspaceWrites writes() {
            return WorkspaceWrites.DIRECT;
        }
    };

    @Test
    void aJavaProviderWithNoModelStillAnswersItsNavigation() {
        Optional<SymbolNavigation> navigation = new JavaProvider(() -> null).navigation(CONTEXT);

        assertTrue(navigation.isPresent(), "Java is bound, so it answers a navigation even while no model is loaded");
        assertEquals("java", navigation.get().language());
    }

    @Test
    void aSearchWithNoModelLoadedIsEmptyAndDoesNotThrow() {
        SymbolNavigation navigation = new JavaSymbolNavigation(() -> null);

        assertTrue(navigation.search(new SymbolQuery("Name", null, 10, null)).isEmpty(),
            "with no model loaded the search has no rows");
    }

    @Test
    void theJavaNavigationAnswersTheThreeReferenceKinds() {
        SymbolNavigation navigation = new JavaSymbolNavigation(() -> null);

        assertEquals(java.util.Set.of(SymbolNavigation.ReferenceKind.REFERENCES,
                SymbolNavigation.ReferenceKind.IMPLEMENTATIONS,
                SymbolNavigation.ReferenceKind.METHOD_REFERENCES),
            navigation.referenceKinds());
    }

    @Test
    void aReferencesCallWithNoModelIsARefusal() {
        SymbolNavigation navigation = new JavaSymbolNavigation(() -> null);

        org.jawata.spi.lang.NavigationRefused refused = org.junit.jupiter.api.Assertions.assertThrows(
            org.jawata.spi.lang.NavigationRefused.class,
            () -> navigation.references(SymbolNavigation.ReferenceKind.REFERENCES,
                new org.jawata.spi.lang.SymbolAddress.Named("a.B#c"),
                new org.jawata.spi.lang.ReferenceScope(null, null, null)));

        assertEquals("PROJECT_NOT_LOADED", refused.code());
    }
}
