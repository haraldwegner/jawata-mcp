package org.jawata.mcp.java.dap;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The engine's project model as the debugger reads it (Sprint 28i, Stage 25, decision 22): for a folder or a file, the loaded project that
 * holds it, with the classpath that project runs on and the classes in it that declare {@code main(String[])}. A launch that names neither a
 * classpath nor a main class takes both from here.
 */
@FunctionalInterface
public interface DapProjectModel {

    /** The model of an engine with no loaded project to answer from: no folder is held by one. */
    DapProjectModel NONE = folderOrFile -> Optional.empty();

    /**
     * @param folderOrFile a folder or a source file
     * @return the loaded project that holds it, or empty when no loaded project holds it
     */
    Optional<ProjectLaunch> holding(Path folderOrFile);

    /**
     * @param classpath   the project's output folders and dependency jars, joined as the runner joins them
     * @param mainClasses every class of the project that declares {@code main(String[])}
     */
    record ProjectLaunch(String classpath, List<MainClass> mainClasses) {}

    /**
     * @param className the class's name as the running program reports it
     * @param source    the source file the class is declared in
     */
    record MainClass(String className, Path source) {}
}
