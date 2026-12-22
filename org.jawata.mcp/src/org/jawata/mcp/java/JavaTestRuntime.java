package org.jawata.mcp.java;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.jawata.mcp.tools.junit.JUnitLaunchHelper;
import org.jawata.mcp.tools.shared.FrameworkDetection;
import org.jawata.spi.lang.JvmTestRuntime;
import org.jawata.spi.lang.ProjectRoots;
import org.jawata.spi.lang.RunnerSpec;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.spi.lang.TestTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Java's {@link TestRuntime}: the forked runner's classpath and the build before a run, for a project the loaded model holds by
 * name. It asks {@link RunnerClasspath} for both (E10 moves that class beside this one and makes {@code run_tests} ask here). Stage 9
 * adds what {@code run_tests} used to read from the Java model itself: the framework, the folder the run starts in, the test at a
 * position, the project's folders, and its runtime classpath.
 */
public final class JavaTestRuntime implements JvmTestRuntime {

    private static final Logger log = LoggerFactory.getLogger(JavaTestRuntime.class);

    private final IJdtService service;

    JavaTestRuntime(IJdtService service) {
        this.service = service;
    }

    @Override
    public RunnerSpec specFor(String projectName, boolean includeTestNg) {
        IJavaProject project = projectNamed(projectName);
        if (project == null) {
            return new RunnerSpec(java.util.List.of(), "no project named " + projectName + " is loaded");
        }
        RunnerClasspath.Assembled assembled = RunnerClasspath.assemble(project, includeTestNg, loadedNamed(projectName).resourceRoots());
        return new RunnerSpec(assembled.isRefused() ? java.util.List.of() : assembled.classpath, assembled.refusalReason);
    }

    @Override
    public Optional<String> buildAndCheck(String projectName, IProgressMonitor monitor) {
        IJavaProject project = projectNamed(projectName);
        if (project == null) {
            return Optional.of("no project named " + projectName + " is loaded");
        }
        return Optional.ofNullable(RunnerClasspath.buildAndCheck(project, monitor));
    }

    @Override
    public java.util.List<Path> filesThatDoNotCompile(String projectName) {
        IJavaProject project = projectNamed(projectName);
        if (project == null) {
            return java.util.List.of();
        }
        // the build verdict's error rows of the last build, one path per file that carries an error; a verdict that cannot be read names none,
        // and then the project is refused as a whole, as before
        try {
            return JavaBuildVerdict.errorsOf(project.getProject()).stream().map(error -> error.filePath()).filter(java.util.Objects::nonNull)
                .map(Path::of).distinct().toList();
        } catch (org.eclipse.core.runtime.CoreException unreadable) {
            return java.util.List.of();
        }
    }

    @Override
    public Optional<String> frameworkFor(String projectName, String requested) {
        IJavaProject project = projectNamed(projectName);
        if (project == null) {
            return Optional.empty();
        }
        JUnitLaunchHelper.TestRunnerKind runner = FrameworkDetection.detect(requested, project);
        if (runner == null) {
            return Optional.empty();
        }
        return Optional.of(requested.equals("auto") ? shortName(runner) : requested);
    }

    /**
     * The forked-JVM run, moved here unchanged from {@code run_tests}: the build and its refusal (a file that does not compile blocks only
     * the tests that reach it, 28h-bugfixes H27 (a)), the runner's classpath, the caller's additions, the folder the module's tests start in,
     * the fork, and the answer the tool has always given for a Java run, which goes into the report's details. A refusal the tool answered as
     * an invalid parameter or an unmet precondition keeps its code, its parameter and its message in the details, for the tool to turn back
     * into the same answer.
     */
    @Override
    public org.jawata.spi.lang.TestReport run(org.jawata.spi.lang.TestSelection selection, IProgressMonitor monitor) {
        String projectName = selection.projectName();
        // Evidence needs compiled classes: build, and refuse honestly on compile errors instead of running tests against stale bytes.
        String buildProblem = buildAndCheck(projectName, monitor).orElse(null);
        // 28h-bugfixes H27 (a), his design of 2026-12-05: a file that does not compile blocks only the tests that reach it, so writers in
        // parallel do not stop each other. The run goes ahead beside the broken files; a test that reaches one fails with the compiler's
        // "Unresolved compilation problem", and then the whole answer is the refusal, naming the file (see brokenFilesReached).
        List<Path> brokenBeside = List.of();
        if (buildProblem != null) {
            brokenBeside = filesThatDoNotCompile(projectName);
            if (brokenBeside.isEmpty()) {
                // Every argument was valid; the project's own state declined (S19 dogfood: it was INVALID_PARAMETER, whose hint sends a
                // caller to re-read the input schema).
                return preconditionRefusal(buildProblem);
            }
        }

        boolean testng = "testng".equalsIgnoreCase(selection.framework());
        RunnerSpec runnerSpec = specFor(projectName, testng);
        if (runnerSpec.isRefused()) {
            return refusal("INVALID_PARAMETER", "project", runnerSpec.refusalReason());
        }
        org.jawata.mcp.execution.ForkedTestRunner.Spec spec = new org.jawata.mcp.execution.ForkedTestRunner.Spec();
        spec.projectName = projectName;
        spec.timeoutSeconds = selection.timeoutSeconds();
        spec.vmArgs.addAll(selection.vmArgs());
        spec.selectPackages.addAll(selection.packages());
        spec.selectClasses.addAll(selection.classes());
        spec.selectMethods.addAll(selection.methods());
        spec.classpath = new ArrayList<>(runnerSpec.classpath());
        // Launch descriptor (Stage 3): caller-supplied runtime-only classpath additions — the plain-Java shape's escape hatch.
        selection.extraClasspath().forEach(entry -> spec.classpath.add(Path.of(entry)));
        // S19-17: the folder of the module that owns the tests, as Maven and Gradle start them, not the JDT project's own folder (a link
        // folder in the studio's cache).
        spec.workingDirectory = workingFolder(projectName);

        org.jawata.mcp.execution.ForkedTestRunner.Result r;
        try {
            r = new org.jawata.mcp.execution.ForkedTestRunner().run(spec);
        } catch (org.jawata.mcp.execution.ForkedTestRunner.SessionLimitException limit) {
            return refusal("INVALID_PARAMETER", "concurrency", limit.getMessage());
        } catch (java.io.IOException | InterruptedException cannotRun) {
            // The interface's run throws nothing checked, and the tool answers any other failure of the run as it always did: an internal
            // error of the failure itself, so it is handed on as it is.
            throw JavaTestRuntime.<RuntimeException>handedOn(cannotRun);
        }

        java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
        if (!brokenBeside.isEmpty()) {
            List<String> reached = org.jawata.mcp.tools.RunTestsTool.brokenFilesReached(r, brokenBeside);
            if (!reached.isEmpty()) {
                return preconditionRefusal("Project '" + projectName + "' has files with compile errors and these tests reached them: "
                    + String.join(", ", reached) + "; tests cannot produce evidence on broken classes. Run compile_workspace for the full list.");
            }
            details.put("filesThatDoNotCompileIgnored", brokenBeside.stream().map(path -> path.getFileName().toString()).toList());
            details.put("filesThatDoNotCompileNote", "these files do not compile and no test of this run reached them, so the run stands beside them");
        }
        org.jawata.mcp.tools.RunTestsTool.appendResult(details, r);

        List<org.jawata.spi.lang.TestRow> rows = new ArrayList<>();
        for (org.jawata.mcp.execution.ForkedTestRunner.CaseResult c : r.failures) {
            rows.add(new org.jawata.spi.lang.TestRow(c.testClass + "#" + c.testMethod,
                "SKIPPED".equalsIgnoreCase(c.status) ? org.jawata.spi.lang.TestRow.Outcome.SKIPPED : org.jawata.spi.lang.TestRow.Outcome.FAILED,
                c.durationMs, c.message == null ? "" : c.message));
        }
        return org.jawata.spi.lang.TestReport.of(rows, r.stdoutTail == null ? "" : r.stdoutTail, details);
    }

    /** Throws a checked failure as it is, past a signature that declares none. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T handedOn(Throwable failure) throws T {
        throw (T) failure;
    }

    /** A refusal the tool answers as a precondition that is not met, with the reason code of a project that does not compile. */
    private static org.jawata.spi.lang.TestReport preconditionRefusal(String message) {
        return refusal("PRECONDITION_NOT_MET", org.jawata.mcp.tools.RunTestsTool.PROJECT_DOES_NOT_COMPILE, message);
    }

    /** A refusal that keeps what the tool needs to answer as it always did: the error code, its parameter or reason code, and the message. */
    private static org.jawata.spi.lang.TestReport refusal(String errorCode, String parameterOrReasonCode, String message) {
        java.util.Map<String, Object> details = new java.util.LinkedHashMap<>();
        details.put("errorCode", errorCode);
        details.put("errorParameter", parameterOrReasonCode);
        details.put("errorMessage", message);
        return new org.jawata.spi.lang.TestReport(List.of(), "", details, Optional.of(message));
    }

    @Override
    public Path workingFolder(String projectName) {
        LoadedProject loaded = loadedNamed(projectName);
        try {
            return loaded == null ? null : TestWorkingFolder.of(loaded);
        } catch (org.eclipse.jdt.core.JavaModelException e) {
            throw new IllegalStateException("the folder of " + projectName + " could not be read: " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<TestTarget> testAt(Path file, int line, int column, boolean wantMethod) {
        try {
            if (!wantMethod) {
                IType type = service.getTypeAtPosition(file, line, column);
                return type == null ? Optional.empty() : Optional.of(new TestTarget(type.getFullyQualifiedName(), null));
            }
            IJavaElement element = service.getElementAtPosition(file, line, column);
            // Walk up if the position landed on a body element rather than the declaration itself.
            for (IJavaElement walk = element; walk != null; walk = walk.getParent()) {
                if (walk instanceof IMethod method) {
                    IType declaring = method.getDeclaringType();
                    return declaring == null ? Optional.empty()
                        : Optional.of(new TestTarget(declaring.getFullyQualifiedName(), method.getElementName()));
                }
            }
            return Optional.empty();
        } catch (Exception e) {
            throw new IllegalStateException("the model could not be read at " + file + ":" + line + ":" + column + ": " + e.getMessage(), e);
        }
    }

    @Override
    public ProjectRoots rootsOf(String projectName) {
        IJavaProject project = projectNamed(projectName);
        List<String> classRoots = new ArrayList<>();
        List<String> sourceRoots = new ArrayList<>();
        if (project == null) {
            return new ProjectRoots(classRoots, sourceRoots);
        }
        // Output folders = class roots (bundle identity); source folders for provenance.
        try {
            org.eclipse.core.resources.IWorkspaceRoot wsRoot = org.eclipse.core.resources.ResourcesPlugin.getWorkspace().getRoot();
            addWorkspacePath(wsRoot, project.getOutputLocation(), classRoots);
            for (IClasspathEntry entry : project.getResolvedClasspath(true)) {
                if (entry.getEntryKind() == IClasspathEntry.CPE_SOURCE) {
                    addWorkspacePath(wsRoot, entry.getPath(), sourceRoots);
                    if (entry.getOutputLocation() != null) {
                        addWorkspacePath(wsRoot, entry.getOutputLocation(), classRoots);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("cannot collect class/source roots: {}", e.getMessage());
        }
        return new ProjectRoots(classRoots, sourceRoots);
    }

    @Override
    public List<String> runtimeClasspath(String projectName) {
        IJavaProject project = projectNamed(projectName);
        Set<String> classpath = new LinkedHashSet<>();
        if (project == null) {
            return List.of();
        }
        try {
            for (var entry : org.eclipse.jdt.launching.JavaRuntime.computeUnresolvedRuntimeClasspath(project)) {
                for (var resolved : org.eclipse.jdt.launching.JavaRuntime.resolveRuntimeClasspathEntry(entry, project)) {
                    if (resolved.getClasspathProperty() == org.eclipse.jdt.launching.IRuntimeClasspathEntry.USER_CLASSES
                            && resolved.getLocation() != null) {
                        classpath.add(resolved.getLocation());
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("the runtime classpath of " + projectName + " could not be computed: " + e.getMessage(), e);
        }
        return List.copyOf(classpath);
    }

    private static void addWorkspacePath(org.eclipse.core.resources.IWorkspaceRoot wsRoot, org.eclipse.core.runtime.IPath path,
            List<String> into) {
        if (path == null) {
            return;
        }
        org.eclipse.core.resources.IResource res = wsRoot.findMember(path);
        org.eclipse.core.runtime.IPath loc = res != null ? res.getLocation() : null;
        String value = loc != null ? loc.toOSString() : path.toOSString();
        if (!into.contains(value)) {
            into.add(value);
        }
    }

    private static String shortName(JUnitLaunchHelper.TestRunnerKind kind) {
        return switch (kind) {
            case JUNIT3 -> "junit3";
            case JUNIT4 -> "junit4";
            case JUNIT5 -> "junit5";
        };
    }

    private IJavaProject projectNamed(String name) {
        LoadedProject loaded = loadedNamed(name);
        return loaded == null ? null : loaded.javaProject();
    }

    private LoadedProject loadedNamed(String name) {
        for (LoadedProject loaded : service.allProjects()) {
            if (loaded.javaProject().getProject().getName().equals(name)) {
                return loaded;
            }
        }
        return null;
    }
}
