package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.ltk.core.refactoring.Change;
import org.jawata.spi.lang.RenameRefused;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.SymbolAddress;
import org.junit.jupiter.api.Test;

class ClangdRenamingTest {

    private static final String SHAPE = "include/geometry/shape.hpp";

    /** The four files the rename of Shape::area touches, in the order of their sorted absolute paths. */
    private static final String[] FOUR = {
        "include/geometry/shape.hpp", "src/circle.cpp", "src/report.cpp", "src/square.cpp"
    };

    private static CppWorkspace workspaceOf(SampleCopy copy) {
        CppWorkspace workspace = new CppWorkspace(() -> System.getenv("PATH"));
        workspace.addProjectAt(copy.root());
        return workspace;
    }

    private static Path fileOf(SampleCopy copy, String relative) {
        return copy.root().resolve(relative).toAbsolutePath().normalize();
    }

    private static List<byte[]> bytesOf(SampleCopy copy) throws IOException {
        List<byte[]> bytes = new ArrayList<>();
        for (String relative : FOUR) {
            bytes.add(Files.readAllBytes(fileOf(copy, relative)));
        }
        return bytes;
    }

    private static Renaming.Prepared renameArea(CppWorkspace workspace, SampleCopy copy) {
        return new ClangdRenaming(workspace).rename(new SymbolAddress.At(fileOf(copy, SHAPE).toString(), 10, 19), "diameter");
    }

    private static int count(String text, String needle) {
        int n = 0;
        int at = text.indexOf(needle);
        while (at >= 0) {
            n++;
            at = text.indexOf(needle, at + needle.length());
        }
        return n;
    }

    @Test
    void theRenameNamesTheFourFilesAndASummary() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            Renaming.Prepared prepared = renameArea(workspace, copy);
            List<Path> expected = new ArrayList<>();
            for (String relative : FOUR) {
                expected.add(fileOf(copy, relative));
            }
            assertEquals(expected, prepared.files());
            assertEquals("rename area to diameter in 4 files", prepared.summary());
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "written by the rename: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void performingTheChangeWritesTheNewNameInAllFourFiles() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            Renaming.Prepared prepared = renameArea(workspace, copy);
            prepared.change().perform(new NullProgressMonitor());

            String report = Files.readString(fileOf(copy, "src/report.cpp"));
            assertTrue(report.contains("first.diameter()") && report.contains("second.diameter()"), "report.cpp: " + report);
            assertFalse(report.contains(".area()"), "report.cpp still names area");

            String shape = Files.readString(fileOf(copy, SHAPE));
            assertTrue(shape.contains("virtual double diameter() const = 0;"), "shape.hpp: " + shape);
            assertEquals(2, count(shape, "double diameter() const override;"), "shape.hpp overrides");
            assertFalse(shape.contains("double area()"), "shape.hpp still declares area");

            for (String relative : new String[] {"src/square.cpp", "src/circle.cpp"}) {
                String text = Files.readString(fileOf(copy, relative));
                assertTrue(text.contains("::diameter() const"), relative + " lacks ::diameter() const");
                assertFalse(text.contains("::area() const"), relative + " still names ::area() const");
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void theUndoGivesBackByteIdenticalFiles() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            Renaming.Prepared prepared = renameArea(workspace, copy);
            Change undo = prepared.change().perform(new NullProgressMonitor());
            assertFalse(Arrays.equals(before.get(0), bytesOf(copy).get(0)), "the performed change wrote nothing to shape.hpp");
            undo.perform(new NullProgressMonitor());
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "not byte-identical after undo: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aSymbolOfASystemHeaderIsRefusedInClangdsOwnSentence() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        Path report = fileOf(copy, "src/report.cpp");
        String text = Files.readString(report);
        int body = text.indexOf("report_total");
        int ret = text.indexOf("return", body);
        int lineStart = text.lastIndexOf('\n', ret) + 1;
        String edited = "#include <cstddef>\n" + text.substring(0, lineStart) + "    std::size_t counted = 0;\n" + text.substring(lineStart);
        Files.writeString(report, edited);
        String[] lines = edited.split("\n", -1);
        int line = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains("std::size_t counted")) {
                line = i;
                break;
            }
        }
        final int row = line;
        final int column = lines[line].indexOf("size_t");
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At(report.toString(), row, column), "counted_type"));
            assertTrue(refused.getMessage().contains("Cannot rename symbol: symbol is not a supported kind"), refused.getMessage());
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "written by a refused rename: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aNamedAddressIsRefused() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.Named("geometry::Shape::area"), "diameter"));
            assertEquals("A C++ rename needs a position: filePath, line and column.", refused.getMessage());
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aPositionOutsideEveryProjectIsRefused() {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At("/tmp/jawata-no-such-project/x.cpp", 0, 0), "y"));
            assertEquals("No C++ project holds /tmp/jawata-no-such-project/x.cpp.", refused.getMessage());
        } finally {
            workspace.close();
            copy.delete();
        }
    }

    @Test
    void aNameThatIsNoIdentifierIsRefusedAndNothingIsWritten() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppWorkspace workspace = workspaceOf(copy);
        try {
            List<byte[]> before = bytesOf(copy);
            RenameRefused refused = assertThrows(RenameRefused.class,
                () -> new ClangdRenaming(workspace).rename(new SymbolAddress.At(fileOf(copy, SHAPE).toString(), 10, 19), "not valid"));
            assertFalse(refused.getMessage().isBlank(), "an empty refusal");
            List<byte[]> after = bytesOf(copy);
            for (int i = 0; i < before.size(); i++) {
                assertTrue(Arrays.equals(before.get(i), after.get(i)), "written by a refused name: " + FOUR[i]);
            }
        } finally {
            workspace.close();
            copy.delete();
        }
    }
}
