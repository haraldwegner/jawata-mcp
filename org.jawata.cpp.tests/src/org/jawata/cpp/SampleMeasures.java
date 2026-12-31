package org.jawata.cpp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The base measures of the C++ sample. Each measure answers the violations it finds in one copy of the sample; an empty
 * list means the measure holds.
 */
final class SampleMeasures {

    /** The 1-based line numbers of the two `.area()` calls of src/report.cpp. */
    static final int[] REPORT_AREA_LINES = {6, 7};

    /** The units the compile database must name, relative to the copy. */
    private static final Set<String> UNITS = Set.of(
        "src/square.cpp", "src/circle.cpp", "src/standalone.cpp", "src/report.cpp", "tests/sample_tests.cpp");

    /** The three named test cases the sample registers with ctest. */
    private static final List<String> CASES = List.of("square_area", "circle_area", "standalone_value");

    /** ctest's summary line when the one case it ran passed, in the wording of every CMake release (see ctestCases). */
    private static final Pattern ONE_CASE_PASSED = Pattern.compile("100% tests passed(, 0 tests failed)? out of 1\\b");

    private static final Pattern FILE_KEY = Pattern.compile("\"file\"\\s*:\\s*\"([^\"]*)\"");

    private SampleMeasures() {
    }

    /**
     * util.hpp is included by no source or header of the copy except shape.hpp, and standalone.cpp includes none of
     * ours (no `#include "` line at all).
     */
    static List<String> includeStructure(Path root) {
        List<String> violations = new ArrayList<>();
        for (Path file : sourcesAndHeaders(root)) {
            String relative = relative(root, file);
            List<String> includes = quotedIncludes(file);
            if (!relative.equals("include/geometry/shape.hpp") && includes.contains("geometry/util.hpp")) {
                violations.add(relative + " includes geometry/util.hpp; only include/geometry/shape.hpp may");
            }
            if (relative.equals("src/standalone.cpp") && !includes.isEmpty()) {
                violations.add(relative + " includes " + includes + "; standalone.cpp includes none of ours");
            }
        }
        return violations;
    }

    /** src/report.cpp holds exactly two lines with `.area()`, and they are the lines named by REPORT_AREA_LINES. */
    static List<String> referencesInReport(Path root) {
        List<String> violations = new ArrayList<>();
        Path report = root.resolve("src").resolve("report.cpp");
        List<String> lines;
        try {
            lines = Files.readAllLines(report);
        } catch (IOException e) {
            violations.add("cannot read src/report.cpp: " + e.getMessage());
            return violations;
        }
        List<Integer> found = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(".area()")) {
                found.add(i + 1);
            }
        }
        List<Integer> expected = new ArrayList<>();
        for (int line : REPORT_AREA_LINES) {
            expected.add(line);
        }
        if (!found.equals(expected)) {
            violations.add("src/report.cpp has .area() on lines " + found + ", expected " + expected);
        }
        return violations;
    }

    /** The configured compile database names exactly the five units, each once. */
    static List<String> compileDatabase(Path root) {
        List<String> violations = new ArrayList<>();
        Path database = root.resolve("build").resolve("compile_commands.json");
        if (!Files.isRegularFile(database)) {
            violations.add("build/compile_commands.json is missing; configure the copy first");
            return violations;
        }
        String text;
        try {
            text = Files.readString(database);
        } catch (IOException e) {
            violations.add("cannot read build/compile_commands.json: " + e.getMessage());
            return violations;
        }
        List<String> named = new ArrayList<>();
        Matcher m = FILE_KEY.matcher(text);
        String prefix = root.toString() + "/";
        while (m.find()) {
            String unit = m.group(1);
            named.add(unit.startsWith(prefix) ? unit.substring(prefix.length()) : unit);
        }
        Set<String> distinct = new TreeSet<>(named);
        if (named.size() != UNITS.size() || !distinct.equals(new TreeSet<>(UNITS))) {
            violations.add("compile database names " + named + ", expected exactly " + new TreeSet<>(UNITS));
        }
        return violations;
    }

    /** Each named test case passes when ctest runs it alone, and a name ctest does not hold is a violation. */
    static List<String> ctestCases(SampleCopy copy) {
        List<String> violations = new ArrayList<>();
        for (String name : CASES) {
            SampleCopy.Result r = copy.ctestCase(name);
            // ctest's summary for one passing case: "100% tests passed, 0 tests failed out of 1" up to CMake 3.x,
            // "100% tests passed out of 1" in newer releases; both say one case ran and it passed.
            if (r.exit != 0 || !ONE_CASE_PASSED.matcher(r.output).find()) {
                violations.add("ctest case " + name + " did not pass exactly once: exit " + r.exit + "\n" + r.output);
            }
        }
        return violations;
    }

    private static List<Path> sourcesAndHeaders(Path root) {
        List<Path> files = new ArrayList<>();
        for (String folder : List.of("include", "src", "tests")) {
            Path dir = root.resolve(folder);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.endsWith(".cpp") || n.endsWith(".hpp") || n.endsWith(".h");
                    })
                    .sorted()
                    .forEach(files::add);
            } catch (IOException e) {
                throw new IllegalStateException("cannot list " + dir + ": " + e.getMessage(), e);
            }
        }
        return files;
    }

    private static List<String> quotedIncludes(Path file) {
        List<String> found = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file)) {
                String t = line.trim();
                if (t.startsWith("#include \"")) {
                    int end = t.indexOf('"', "#include \"".length());
                    if (end > 0) {
                        found.add(t.substring("#include \"".length(), end));
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + file + ": " + e.getMessage(), e);
        }
        return found;
    }

    private static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }
}
