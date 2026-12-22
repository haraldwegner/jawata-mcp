package org.jawata.spi.lang;

import java.util.List;

/**
 * What a run is asked to run: the whole suite of a project (all three lists empty) or tests by name.
 *
 * @param projectName    the project the run is for, as the language names it
 * @param framework      the test framework the caller asked for ({@code auto} lets the language detect it)
 * @param packages       the packages whose tests run
 * @param classes        the test classes that run
 * @param methods        the test methods that run, each written {@code pkg.Class#method}
 * @param timeoutSeconds the bound on the run's wall time
 * @param vmArgs         arguments the caller adds to the runtime that runs the tests (a JVM language's; empty for others)
 * @param extraClasspath runtime-only classpath additions the caller supplies (a JVM language's; empty for others)
 */
public record TestSelection(String projectName, String framework, List<String> packages, List<String> classes, List<String> methods,
        int timeoutSeconds, List<String> vmArgs, List<String> extraClasspath) {

    /** A selection that carries no launch additions: the six facts every language's run needs. */
    public TestSelection(String projectName, String framework, List<String> packages, List<String> classes, List<String> methods,
            int timeoutSeconds) {
        this(projectName, framework, packages, classes, methods, timeoutSeconds, List.of(), List.of());
    }

    /** Whether the selection names no package, class or method, which is the whole suite. */
    public boolean isWholeSuite() {
        return packages.isEmpty() && classes.isEmpty() && methods.isEmpty();
    }
}
