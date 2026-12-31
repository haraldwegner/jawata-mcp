package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RowPathsTest {

    @Test
    void windowsPathTextEndsWithForwardSlashTail() {
        assertTrue(RowPaths.endsWithPath(
                "C:\\Users\\runneradmin\\AppData\\Local\\Temp\\jawata-cppsample-1\\include\\geometry\\shape.hpp",
                "geometry/shape.hpp"));
    }

    @Test
    void linuxPathTextEndsWithForwardSlashTail() {
        assertTrue(RowPaths.endsWithPath("/tmp/jawata-cppsample-1/include/geometry/shape.hpp", "geometry/shape.hpp"));
    }

    @Test
    void partialFirstNameIsNotAMatch() {
        assertFalse(RowPaths.endsWithPath("C:\\x\\include\\xgeometry\\shape.hpp", "geometry/shape.hpp"));
    }

    @Test
    void partialLastNameIsNotAMatch() {
        assertFalse(RowPaths.endsWithPath("C:\\x\\include\\geometry\\xshape.hpp", "geometry/shape.hpp"));
    }

    @Test
    void nullMatchesNothing() {
        assertFalse(RowPaths.endsWithPath(null, "geometry/shape.hpp"));
    }
}
