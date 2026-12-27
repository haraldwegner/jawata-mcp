package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolNavigation.ReferenceKind;
import org.jawata.spi.lang.SymbolRef;
import org.jawata.spi.lang.SymbolRefs;
import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M9 slice E: the sample's search and references answered by the REAL clangd on this machine, through the
 * provider's own navigation. Each test makes a fresh configured sample copy and closes its workspace and copy at the end.
 */
class CppSampleNavigationLiveTest {

    private static final String AREA = "geometry::Shape::area";

    /** A fresh sample copy, its provider's workspace with the sample added and every session indexed, and the provider's navigation. */
    private static final class Live implements AutoCloseable {
        final SampleCopy copy;
        final CppWorkspace workspace;
        final SymbolNavigation navigation;

        Live() throws Exception {
            ClangdInstall install = ClangdInstall.find(System.getenv("PATH")).install();
            if (install == null || install.major() < 20) {
                fail("no clangd >= 20 on the machine");
            }
            copy = SampleCopy.fresh();
            copy.configure();
            CppProvider provider = new CppProvider(() -> System.getenv("PATH"));
            workspace = (CppWorkspace) provider.workspace(null).orElseThrow();
            workspace.addProjectAt(copy.root());
            for (ClangdSession session : workspace.sessions(null)) {
                session.awaitProgress(p -> p.phase() == ClangdSession.IndexProgress.Phase.READY, Duration.ofSeconds(60));
            }
            navigation = provider.navigation(null).orElseThrow();
        }

        Path shapeHeader() {
            return copy.root().resolve("include/geometry/shape.hpp");
        }

        @Override
        public void close() {
            try {
                workspace.close();
            } finally {
                copy.delete();
            }
        }
    }

    private static List<SymbolRef> rowsIn(SymbolRefs refs, String fileSuffix) {
        return refs.rows().stream().filter(r -> r.filePath().endsWith(fileSuffix)).collect(Collectors.toList());
    }

    @Test
    void searchOfAreaFindsTheShapeMethod() throws Exception {
        try (Live live = new Live()) {
            List<SymbolNavigation.SymbolHit> hits = live.navigation.search(
                new SymbolNavigation.SymbolQuery("area", null, 50, null));
            SymbolNavigation.SymbolHit area = hits.stream()
                .filter(h -> AREA.equals(h.qualifiedName())).findFirst()
                .orElseThrow(() -> new AssertionError("no hit with qualifiedName " + AREA + " among: "
                    + hits.stream().map(SymbolNavigation.SymbolHit::qualifiedName).collect(Collectors.toList())));
            assertEquals("area", area.name());
            assertEquals("Method", area.kind());
            assertEquals(live.shapeHeader().toString(), area.filePath());
            assertEquals(10, area.line());
            assertEquals(19, area.column());
        }
    }

    @Test
    void referencesOfAreaAreTheKnownCallsInReportCpp() throws Exception {
        try (Live live = new Live()) {
            SymbolRefs refs = live.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.Named(AREA), new ReferenceScope(null, null, null));
            List<SymbolRef> inReport = rowsIn(refs, "report.cpp");
            assertEquals(List.of(5, 6), inReport.stream().map(SymbolRef::line).sorted().collect(Collectors.toList()));
            assertEquals(refs.rows().size(), refs.total(), "the total is the number of rows");
        }
    }

    @Test
    void implementationsOfAreaAreTwoOverridesNamedAreaInTheSample() throws Exception {
        try (Live live = new Live()) {
            SymbolRefs refs = live.navigation.references(ReferenceKind.IMPLEMENTATIONS,
                new SymbolAddress.Named(AREA), new ReferenceScope(null, null, null));
            List<SymbolRef> rows = refs.rows();
            assertEquals(2, rows.size(), "two implementations: " + rows);
            Set<String> allowed = Set.of("include/geometry/shape.hpp", "src/square.cpp", "src/circle.cpp");
            for (SymbolRef row : rows) {
                assertEquals("area", row.name(), "name of " + row);
                assertEquals("area", row.method(), "method of " + row);
                assertEquals("Method", row.kind(), "kind of " + row);
                Path file = Path.of(row.filePath());
                assertTrue(file.startsWith(live.copy.root()), "under the copy's root: " + row);
                String relative = live.copy.root().relativize(file).toString();
                assertTrue(allowed.contains(relative), "one of the sample's area files: " + row);
                String text = Files.readAllLines(file).get(row.line());
                assertTrue(text.startsWith("area", row.column()), "the text at the row starts with area: " + row + " is " + text);
            }
            SymbolRef first = rows.get(0);
            SymbolRef second = rows.get(1);
            assertNotEquals(List.of(first.filePath(), first.line(), first.column()),
                List.of(second.filePath(), second.line(), second.column()), "the two rows are at different places");
        }
    }

    @Test
    void referencesAskedByPositionAreTheSameReportCppRows() throws Exception {
        try (Live live = new Live()) {
            SymbolRefs byName = live.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.Named(AREA), new ReferenceScope(null, null, null));
            SymbolRefs byPosition = live.navigation.references(ReferenceKind.REFERENCES,
                new SymbolAddress.At(live.shapeHeader().toString(), 10, 19), new ReferenceScope(null, null, null));
            assertEquals(
                rowsIn(byName, "report.cpp").stream().map(r -> r.line() + ":" + r.column()).collect(Collectors.toList()),
                rowsIn(byPosition, "report.cpp").stream().map(r -> r.line() + ":" + r.column()).collect(Collectors.toList()));
            assertTrue(!rowsIn(byPosition, "report.cpp").isEmpty(), "the position answers the report.cpp rows");
        }
    }
}
