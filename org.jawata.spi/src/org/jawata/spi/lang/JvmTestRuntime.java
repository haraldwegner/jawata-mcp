package org.jawata.spi.lang;

import java.util.List;

/**
 * A {@link TestRuntime} whose tests run in a forked JVM: the members only such a run needs, which asked of any other language's runtime
 * would have no answer. Java's runtime is one; the coverage, async-start and mutation paths of {@code run_tests} reach it through this type.
 */
public interface JvmTestRuntime extends TestRuntime {

    /** The runner's classpath for this project, or the reason it cannot be assembled. */
    RunnerSpec specFor(String projectName, boolean includeTestNg);

    /**
     * @param projectName the project, by the name the language builds it under
     * @return where its classes are built and where its sources are
     */
    ProjectRoots rootsOf(String projectName);

    /**
     * @param projectName the project, by the name the language builds it under
     * @return everything its own code needs at run time, as paths, without the runner's tools added
     */
    List<String> runtimeClasspath(String projectName);
}
