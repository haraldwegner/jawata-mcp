package org.jawata.mcp.tools.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * S10c-5 instruction 2: {@link FormatterProfile} reads the settings of the first profile in an Eclipse formatter profile file, refuses a
 * path that does not exist or a file with no profile by naming the path, and answers an empty map when no profile is configured.
 */
class FormatterProfileTest {

    @TempDir
    Path folder;

    /** A file with two profiles answers the settings of the first only. */
    @Test
    @DisplayName("a profile file with two profiles answers the settings of the first only")
    void theFirstProfileOnly() throws Exception {
        Path file = folder.resolve("two.xml");
        Files.writeString(file, "<profiles version=\"21\">"
            + "<profile name=\"first\"><setting id=\"org.eclipse.jdt.core.formatter.tabulation.char\" value=\"space\"/></profile>"
            + "<profile name=\"second\"><setting id=\"org.eclipse.jdt.core.formatter.tabulation.size\" value=\"8\"/></profile>"
            + "</profiles>");

        Map<String, String> settings = FormatterProfile.read(file);

        assertEquals(Map.of("org.eclipse.jdt.core.formatter.tabulation.char", "space"), settings);
    }

    /** A path that does not exist is refused with an IllegalArgumentException that holds the path. */
    @Test
    @DisplayName("a path that does not exist throws IllegalArgumentException naming the path")
    void aMissingFileIsRefusedNamingThePath() {
        Path missing = folder.resolve("missing.xml");

        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> FormatterProfile.read(missing));

        assertTrue(refusal.getMessage().contains(missing.toString()), refusal.getMessage());
    }

    /** A file with no profile element is refused with an IllegalArgumentException that names the path. */
    @Test
    @DisplayName("a file with no profile element throws IllegalArgumentException naming the path")
    void aFileWithNoProfileIsRefusedNamingThePath() throws Exception {
        Path file = folder.resolve("empty.xml");
        Files.writeString(file, "<profiles version=\"21\"></profiles>");

        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> FormatterProfile.read(file));

        assertTrue(refusal.getMessage().contains(file.toString()), refusal.getMessage());
    }

    /** With the setting empty, configured() answers an empty map, which is the built-in formatting. */
    @Test
    @DisplayName("an empty formatter-profile setting answers an empty map, the built-in formatting")
    void anEmptySettingAnswersNoSettings() {
        String before = System.getProperty("jawata.formatter.profile");
        System.setProperty("jawata.formatter.profile", "");
        try {
            assertTrue(FormatterProfile.configured().isEmpty(), "the empty setting must answer no settings");
        } finally {
            if (before == null) {
                System.clearProperty("jawata.formatter.profile");
            } else {
                System.setProperty("jawata.formatter.profile", before);
            }
        }
    }

    /** The project copy whose sources the editFor tests format; the fixture is loaded fresh for each test. */
    @org.junit.jupiter.api.extension.RegisterExtension
    org.jawata.mcp.fixtures.TestProjectHelper helper = new org.jawata.mcp.fixtures.TestProjectHelper();

    private org.jawata.resident.workspace.JdtServiceImpl service;

    @org.junit.jupiter.api.BeforeEach
    void setUpFixtureCopy() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
    }

    /**
     * With a profile that sets two-space indents, editFor lays the class out with two-space indents; with no profile it keeps tabs. The
     * control states the tab character it relies on, because the engine's first Java tool call in a JVM sets the workspace to spaces.
     */
    @Test
    @DisplayName("a formatter profile sets two-space indents in editFor, and the unit with no profile keeps tabs")
    void aProfileSetsTheIndentEditForUses() throws Exception {
        String source = "package com.example;\npublic class Messy {\npublic int add(int a,int b){return a+b;}\n}\n";
        Path profile = folder.resolve("spaces.xml");
        Files.writeString(profile, "<profiles version=\"21\"><profile name=\"spaces\">"
            + "<setting id=\"org.eclipse.jdt.core.formatter.tabulation.char\" value=\"space\"/>"
            + "<setting id=\"org.eclipse.jdt.core.formatter.tabulation.size\" value=\"2\"/>"
            + "</profile></profiles>");
        org.eclipse.jdt.core.ICompilationUnit unit = messyUnit(source);
        String before = System.getProperty("jawata.formatter.profile");
        java.util.Hashtable<String, String> optionsBefore = org.eclipse.jdt.core.JavaCore.getOptions();
        java.util.Hashtable<String, String> tabOptions = new java.util.Hashtable<>(optionsBefore);
        tabOptions.put(org.eclipse.jdt.core.formatter.DefaultCodeFormatterConstants.FORMATTER_TAB_CHAR, org.eclipse.jdt.core.JavaCore.TAB);
        org.eclipse.jdt.core.JavaCore.setOptions(tabOptions);
        try {
            System.clearProperty("jawata.formatter.profile");
            String plain = formatWithEditFor(unit, source);
            System.setProperty("jawata.formatter.profile", profile.toString());
            String profiled = formatWithEditFor(unit, source);

            assertTrue(plain.contains("\n\tpublic int add"), "control: no profile keeps tab indents: " + plain);
            assertTrue(profiled.contains("\n  public int add"), "the profile gives two-space indents: " + profiled);
        } finally {
            restoreProfileSetting(before);
            org.eclipse.jdt.core.JavaCore.setOptions(optionsBefore);
        }
    }

    /** A profile path that does not exist makes editFor throw an IllegalArgumentException that holds the path. */
    @Test
    @DisplayName("editFor refuses a configured profile path that does not exist, naming the path")
    void aMissingProfileIsNotSwallowedByEditFor() throws Exception {
        String source = "package com.example;\npublic class Messy {\n}\n";
        org.eclipse.jdt.core.ICompilationUnit unit = messyUnit(source);
        Path missing = folder.resolve("absent.xml");
        String before = System.getProperty("jawata.formatter.profile");
        try {
            System.setProperty("jawata.formatter.profile", missing.toString());

            IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
                () -> formatWithEditFor(unit, source));

            assertTrue(refusal.getMessage().contains(missing.toString()), refusal.getMessage());
        } finally {
            restoreProfileSetting(before);
        }
    }

    /** Writes the given source as the project copy's Messy class and answers its compilation unit. */
    private org.eclipse.jdt.core.ICompilationUnit messyUnit(String source) throws Exception {
        Path messy = service.allProjects().iterator().next().projectRoot().resolve("src/main/java/com/example/Messy.java");
        Files.createDirectories(messy.getParent());
        Files.writeString(messy, source);
        service.getJavaProject().getProject().refreshLocal(
            org.eclipse.core.resources.IResource.DEPTH_INFINITE,
            new org.eclipse.core.runtime.NullProgressMonitor());
        return org.eclipse.jdt.core.JavaCore.createCompilationUnitFrom(
            service.getJavaProject().getProject().getFile("src/main/java/com/example/Messy.java"));
    }

    /** Lays out the whole of the source with SourceFormatting.editFor and answers the formatted text. */
    private static String formatWithEditFor(org.eclipse.jdt.core.ICompilationUnit unit, String source) throws Exception {
        org.eclipse.text.edits.TextEdit edit = SourceFormatting.editFor(unit, source, 0, source.length(), "\n");
        org.eclipse.jface.text.Document document = new org.eclipse.jface.text.Document(source);
        if (edit != null) {
            edit.apply(document);
        }
        return document.get();
    }

    /** Puts the profile setting back to the value it had before the test changed it. */
    private static void restoreProfileSetting(String before) {
        if (before == null) {
            System.clearProperty("jawata.formatter.profile");
        } else {
            System.setProperty("jawata.formatter.profile", before);
        }
    }
}
