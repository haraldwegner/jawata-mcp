package org.jawata.mcp.tools.refactoring;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.refactoring.RecipeEngine;
import org.jawata.mcp.tools.data.SettersToConstruction;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * 28h z150: the step between Extract Class and the record, asked directly, on pairs of classes written by hand.
 *
 * <p>{@code ExtractClassThenRecordTest} reaches this step only through what JDT's Extract Class writes, and JDT writes a few shapes.
 * The step's own rule is wider than that: a class nested in its holder's file, a setter somebody else calls, a setter inside a
 * branch, a field that carries its value. Those are here, so a branch of the rule that Extract Class never reaches is not a branch
 * nothing ever ran.</p>
 */
class SettersToConstructionTest {

    /** The built class is nested in the holder's file: both are rewritten in ONE file. */
    private static final String METER = """
        package com.example.z150y;

        public class Meter {
            private Reading reading = new Reading();
            private final String place;

            public Meter(String place, int value, String unit) {
                this.place = place;
                reading.setValue(value);
                this.reading.setUnit(unit);
            }

            public String line() {
                return place + ": " + reading.getValue() + " " + reading.getUnit();
            }

            public static class Reading {
                private int value;
                private String unit;

                public Reading() {
                }

                public int getValue() {
                    return value;
                }

                public void setValue(int value) {
                    this.value = value;
                }

                public String getUnit() {
                    return unit;
                }

                public void setUnit(String unit) {
                    this.unit = unit;
                }
            }
        }
        """;

    /** DECLINED: the built class's own field carries a value where it is declared. */
    private static final String SCALE = """
        package com.example.z150y;

        public class Scale {
            private Weight weight = new Weight();

            public Scale(int grams) {
                this.weight.setGrams(grams);
            }

            public int grams() {
                return weight.getGrams();
            }

            public static class Weight {
                private int grams;
                private String unit = "g";

                public int getGrams() {
                    return grams;
                }

                public void setGrams(int grams) {
                    this.grams = grams;
                }

                public void setUnit(String unit) {
                    this.unit = unit;
                }

                public String getUnit() {
                    return unit;
                }
            }
        }
        """;

    /** DECLINED: the value is set inside a branch, so no single statement of the constructor settles it. */
    private static final String GAUGE = """
        package com.example.z150y;

        public class Gauge {
            private Level level = new Level();

            public Gauge(int height) {
                if (height > 0) {
                    this.level.setHeight(height);
                } else {
                    this.level.setHeight(0);
                }
            }

            public int height() {
                return level.getHeight();
            }

            public static class Level {
                private int height;

                public int getHeight() {
                    return height;
                }

                public void setHeight(int height) {
                    this.height = height;
                }
            }
        }
        """;

    /** DECLINED: another class sets the value later (Refill, in its own file). */
    private static final String TANK = """
        package com.example.z150y;

        public class Tank {
            Volume volume = new Volume();

            public Tank(int litres) {
                this.volume.setLitres(litres);
            }
        }
        """;

    private static final String VOLUME = """
        package com.example.z150y;

        public class Volume {
            private int litres;

            public int getLitres() {
                return litres;
            }

            public void setLitres(int litres) {
                this.litres = litres;
            }
        }
        """;

    private static final String REFILL = """
        package com.example.z150y;

        public class Refill {
            public void top(Tank tank) {
                tank.volume.setLitres(100);
            }
        }
        """;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private Path pkg;

    @BeforeEach
    void loadTheFixtureWithTheHandWrittenPairs() throws Exception {
        Path injected = helper.copyFixture("simple-maven").resolve("src/main/java/com/example/z150y");
        Files.createDirectories(injected);
        Map<String, String> classes = Map.of("Meter", METER, "Scale", SCALE, "Gauge", GAUGE, "Tank", TANK, "Volume", VOLUME, "Refill", REFILL);
        for (Map.Entry<String, String> each : classes.entrySet()) {
            Files.writeString(injected.resolve(each.getKey() + ".java"), each.getValue(), StandardCharsets.UTF_8);
        }
        service = helper.loadProjectCopy("simple-maven");
        pkg = service.getProjectRoot().resolve("src/main/java/com/example/z150y");
    }

    private SettersToConstruction.Prepared asked(String holder, String built, String field) throws Exception {
        return SettersToConstruction.prepare(service, service.findType("com.example.z150y." + holder),
            service.findType("com.example.z150y." + built), field);
    }

    @Test
    @DisplayName("a class nested in its holder's file: one file is rewritten, the object is built once, and the result compiles")
    void aNestedClassIsBuiltOnceInItsHoldersFile() throws Exception {
        SettersToConstruction.Prepared prepared = asked("Meter", "Meter.Reading", "reading");
        assertNull(prepared.declined(), "the step declined a pair it must take");
        assertNotNull(prepared.change(), "no reason and no change either");

        // Performed the way the extract tool performs it, so the end state is compiled and judged by the same engine.
        RecipeEngine.Result result = RecipeEngine.run("build Reading once", List.of(prepared::change), service);

        String meter = Files.readString(pkg.resolve("Meter.java"), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
        assertAll(
            () -> assertTrue(result.ok(), () -> "the change could not be performed: " + result.error()),
            () -> assertEquals(List.of(), result.introducedErrors(), "the rewritten file does not compile: " + meter),
            () -> assertTrue(meter.contains("private final Reading reading;"), "the holder's field is not final and without a value: " + meter),
            () -> assertTrue(meter.contains("this.place = place; this.reading = new Reading(value, unit); }"),
                "the two setter calls are not one construction where the first stood: " + meter),
            () -> assertTrue(meter.contains("private final int value;") && meter.contains("private final String unit;"),
                "the built class's fields are not final: " + meter),
            () -> assertTrue(meter.contains("public Reading(int value, String unit) { this.value = value; this.unit = unit; }"),
                "the built class does not take its values in a constructor: " + meter),
            () -> assertFalse(meter.contains("setValue") || meter.contains("setUnit") || meter.contains("public Reading() {"),
                "a setter or the empty constructor is left: " + meter));
    }

    /** What a declined pair owes: the reason in the words of its own case, no change, and both files untouched. */
    private void declinedBecause(String holder, String built, String field, String itsOwnWords) throws Exception {
        String before = Files.readString(pkg.resolve(holder + ".java"), StandardCharsets.UTF_8);

        SettersToConstruction.Prepared prepared = asked(holder, built, field);

        assertAll(
            () -> assertNull(prepared.change(), "a change was built for a pair the step must decline"),
            () -> assertTrue(String.valueOf(prepared.declined()).contains(itsOwnWords),
                "the reason is not the one of this case (wanted '" + itsOwnWords + "'): " + prepared.declined()),
            () -> assertEquals(before, Files.readString(pkg.resolve(holder + ".java"), StandardCharsets.UTF_8), "asking changed the file"));
    }

    @Test
    @DisplayName("DECLINED: a field of the built class that carries its value where it is declared")
    void aBuiltFieldWithItsOwnValueDeclines() throws Exception {
        declinedBecause("Scale", "Scale.Weight", "weight", "'unit' has its value where it is declared (\"g\")");
    }

    @Test
    @DisplayName("DECLINED: a value set inside a branch of the constructor")
    void aSetterInsideABranchDeclines() throws Exception {
        declinedBecause("Gauge", "Gauge.Level", "level", "outside the direct statements of a constructor of Gauge");
    }

    @Test
    @DisplayName("DECLINED: a setter that another file calls")
    void aSetterCalledFromAnotherFileDeclines() throws Exception {
        declinedBecause("Tank", "Volume", "volume", "is also set from Refill.java");
    }
}
