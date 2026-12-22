package org.jawata.mcp.tools.verification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.launching.IRuntimeClasspathEntry;
import org.eclipse.jdt.launching.JavaRuntime;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ErrorInfo;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.RunTestsTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sprint 12 (v1.6.0) — {@code run_tests} validation; Sprint 23 (D1) — the
 * happy-path tests are LIVE: the forked-runner spine compiles the fixture
 * through JDT (the simple-maven pom now declares the Jupiter API) and runs
 * its tests in a real forked JVM, so the three formerly-@Disabled tests
 * execute end-to-end in the in-framework suite. Safe-execution proofs
 * (timeout/reap, memory bound, env allowlist) live in
 * {@link ForkedRunnerSafetyTest}.
 */
class RunTestsToolTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private RunTestsTool tool;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        tool = new RunTestsTool(() -> service, new org.jawata.mcp.java.JavaProvider(() -> service)::testRuntime);
        objectMapper = new ObjectMapper();
    }

    @Test
    @DisplayName("validation: missing scope returns INVALID_PARAMETER")
    void validation_missingScope() {
        ObjectNode args = objectMapper.createObjectNode();
        ToolResponse r = tool.execute(args);
        assertFalse(r.isSuccess());
        ErrorInfo err = r.getError();
        assertNotNull(err);
        assertEquals(ErrorInfo.INVALID_PARAMETER, err.getCode(),
            "expected INVALID_PARAMETER; got: " + err);
    }

    @Test
    @DisplayName("validation: scope.kind unknown returns INVALID_PARAMETER")
    void validation_unknownScopeKind() {
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "totally-bogus");
        ToolResponse r = tool.execute(args);
        assertFalse(r.isSuccess());
        assertEquals(ErrorInfo.INVALID_PARAMETER, r.getError().getCode(),
            "expected INVALID_PARAMETER; got: " + r.getError());
    }

    @Test
    @DisplayName("validation: kind=package without packageName is INVALID_PARAMETER")
    void validation_packageMissingPackageName() {
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "package");
        ToolResponse r = tool.execute(args);
        assertFalse(r.isSuccess());
        assertEquals(ErrorInfo.INVALID_PARAMETER, r.getError().getCode(),
            "expected INVALID_PARAMETER; got: " + r.getError());
    }

    // ========== Schema documentation contract tests (v1.7.1 / bug #3) ==========
    // Pin the documented input-combination rules so accidental edits to the
    // description block surface as test failures.

    @Test
    @DisplayName("schema doc spells out {typeName, methodName} combination for kind=method")
    void schema_methodScopeDescription_mentionsTypeNameMethodName() {
        String desc = tool.getDescription();
        assertTrue(desc.contains("{typeName, methodName}"),
            "Description must explicitly document the {typeName, methodName} combination; got:\n" + desc);
    }

    @Test
    @DisplayName("schema doc spells out {filePath, line, column} combination for kind=method")
    void schema_methodScopeDescription_mentionsFilePathLineColumn() {
        String desc = tool.getDescription();
        assertTrue(desc.contains("{filePath, line, column}"),
            "Description must explicitly document the {filePath, line, column} combination; got:\n" + desc);
    }

    @Test
    @DisplayName("schema doc explicitly rejects {filePath, methodName} combination (the bugs.md #3 misleading hint)")
    void schema_methodScopeDescription_doesNotImplyFilePathMethodName() {
        String desc = tool.getDescription();
        // The literal phrase "{filePath, methodName}" may appear once if we
        // explicitly mention "NOT valid". Make sure it ONLY appears in a
        // negative context.
        if (desc.contains("{filePath, methodName}")) {
            assertTrue(desc.contains("NOT a valid") || desc.contains("not a valid")
                || desc.contains("NOT valid")  || desc.contains("not valid"),
                "If {filePath, methodName} appears, it MUST be in a negative context "
                  + "(\"NOT a valid combination\"); got:\n" + desc);
        }
    }

    @Test
    @DisplayName("methodName field description documents the typeName pairing rule")
    void schema_methodNameField_documentsTypeNamePairing() {
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> root = (java.util.Map<String, Object>) tool.getInputSchema();
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> props = (java.util.Map<String, Object>) root.get("properties");
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> scope = (java.util.Map<String, Object>) props.get("scope");
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> scopeProps = (java.util.Map<String, Object>) scope.get("properties");
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> methodNameProp = (java.util.Map<String, Object>) scopeProps.get("methodName");

        String methodNameDesc = (String) methodNameProp.get("description");
        assertTrue(methodNameDesc.contains("typeName"),
            "methodName description must mention typeName as the pairing field; got: " + methodNameDesc);
    }

    // ========== Bug #1 full-fix smoke (Sprint 14 / v1.8.0) ==========
    // The v1.7.1 workaround dispatch is gone. Plain Maven / Gradle projects
    // now flow through the same JDT JUnit launcher path as PDE, with an
    // explicit pre-computed runtime classpath that avoids the
    // Bundle.getHeaders() NPE. The smoke below verifies the classpath
    // computation step (the load-bearing change) succeeds for a plain Maven
    // project; end-to-end JVM-spawning happy-path coverage still waits on the
    // fixture-build pipeline (see @Disabled tests below).

    @Test
    @DisplayName("Bug #1: JavaRuntime.computeUnresolvedRuntimeClasspath succeeds on plain Maven without NPE")
    void mavenProject_runtimeClasspathMementos_resolveWithoutNpe() throws Exception {
        // simple-maven is loaded in @BeforeEach. The fix in JUnitLaunchHelper
        // calls JavaRuntime.computeUnresolvedRuntimeClasspath on this exact
        // shape of project to populate ATTR_CLASSPATH on the launch config,
        // sidestepping the JDT launcher's PluginClasspathProvider path that
        // NPEs on a missing OSGi Bundle. If this returns non-empty without
        // throwing, the load-bearing side of the fix works for Maven.
        IJavaProject jp = helper.getService().allProjects().iterator().next().javaProject();
        IRuntimeClasspathEntry[] entries = JavaRuntime.computeUnresolvedRuntimeClasspath(jp);
        assertNotNull(entries, "computeUnresolvedRuntimeClasspath must not return null");
        assertTrue(entries.length > 0,
            "computeUnresolvedRuntimeClasspath must return at least one entry for a Maven project; got 0");
        for (IRuntimeClasspathEntry entry : entries) {
            String memento = entry.getMemento();
            assertNotNull(memento, "Each entry must produce a non-null memento (used by ATTR_CLASSPATH)");
            assertFalse(memento.isBlank(), "Each entry's memento must be non-blank; got: '" + memento + "'");
        }
    }

    @Test
    @DisplayName("Bug #1 end-to-end: triggering run_tests on plain Maven does not surface Bundle.getHeaders / OSGi NPE")
    void runTests_plainMaven_doesNotNpeEndToEnd() {
        // End-to-end NPE-avoidance smoke. The simple-maven fixture has test
        // sources but no compiled .class files (the fixture-build pipeline is
        // separate work — see the @Disabled happy-path tests below). So the
        // actual launch is expected to FAIL — what we're verifying is the
        // SHAPE of the failure:
        //   - PRE-FIX behaviour (v1.7.1): the OSGi NPE on Bundle.getHeaders()
        //     surfaced as INTERNAL_ERROR.
        //   - WITH FIX (v1.8.0): the launch proceeds far enough to fail on
        //     something else (test class not found, empty results, timeout, …)
        //     but NEVER on Bundle.getHeaders().
        // Short timeout caps the wait — the launch fails fast or times out
        // bounded.
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "method");
        scope.put("typeName", "com.example.SampleTest");
        scope.put("methodName", "testAddition");
        args.put("framework", "junit5");
        args.put("timeoutSeconds", 8);

        ToolResponse r = tool.execute(args);

        String allText;
        if (r.isSuccess()) {
            allText = String.valueOf(r.getData());
        } else {
            allText = (r.getError().getCode() + " : " + r.getError().getMessage()
                + " | " + r.getError().getHint());
        }
        assertFalse(allText.contains("Bundle.getHeaders"),
            "Response must not mention Bundle.getHeaders (PRE-FIX OSGi NPE substring); got: " + allText);
        assertFalse(allText.contains("\"bundle\" is null"),
            "Response must not mention the canonical Bundle-was-null NPE phrase; got: " + allText);
    }

    @Test
    @DisplayName("a run that discovered NOTHING says so, and a run that found tests does not")
    void zeroDiscovery_isNotReportedAsAPassingRun() {
        // THE CASE. Sprint 28g S3, D7d: before the note, this answered success with
        // total=0 failed=0 evidenceFinalized=true — byte-identical in shape to a class
        // that simply has no tests, and to a run that worked. Measured on a real project:
        // a class find_tests enumerated with FIVE methods answered exactly these zeros.
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "class");
        scope.put("typeName", "com.example.NoSuchTestClassAtAll");
        args.put("framework", "junit5");
        args.put("timeoutSeconds", 120);
        ToolResponse r = tool.execute(args);

        // Whether the tool refuses or runs empty is its own business; what it may NOT do
        // is report zeros that read as green. If it refuses, that is already honest.
        if (r.isSuccess()) {
            java.util.Map<String, Object> summary = summaryOf(r);
            assertEquals(0, summary.get("total"), "summary: " + summary);
            assertNotNull(summary.get("discoveryNote"),
                "a zero-discovery run must SAY it discovered nothing; got: " + summary);
            assertTrue(String.valueOf(summary.get("discoveryNote"))
                    .contains("NOT the same answer as a passing run"),
                "the note must deny the reading it exists to prevent; got: " + summary);
        }

        // THE CONTROL, and without it the assertion above would pass against a tool that
        // stamped the note on every run — which would destroy the distinction rather than
        // make it.
        ObjectNode realArgs = objectMapper.createObjectNode();
        ObjectNode realScope = realArgs.putObject("scope");
        realScope.put("kind", "method");
        realScope.put("typeName", "com.example.SampleTest");
        realScope.put("methodName", "testAddition");
        realArgs.put("framework", "junit5");
        realArgs.put("timeoutSeconds", 120);
        ToolResponse real = tool.execute(realArgs);
        assertTrue(real.isSuccess(), "got: " + real.getError());
        java.util.Map<String, Object> realSummary = summaryOf(real);
        assertEquals(1, realSummary.get("total"), "summary: " + realSummary);
        assertFalse(realSummary.containsKey("discoveryNote"),
            "a run that found and ran a test must NOT carry the zero-discovery note; got: "
                + realSummary);
    }

    @Test
    @DisplayName("happy: methodScope on testAddition returns one passed result")
    void happy_methodScope_returnsPassed() {
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "method");
        scope.put("typeName", "com.example.SampleTest");
        scope.put("methodName", "testAddition");
        args.put("framework", "junit5");
        args.put("timeoutSeconds", 120);
        ToolResponse r = tool.execute(args);
        assertTrue(r.isSuccess(), "got: " + r.getError());
        java.util.Map<String, Object> summary = summaryOf(r);
        assertEquals(1, summary.get("total"), "summary: " + summary);
        assertEquals(1, summary.get("passed"), "summary: " + summary);
        assertEquals(0, summary.get("failed"), "summary: " + summary);
        assertEquals(Boolean.TRUE, summary.get("evidenceFinalized"), "summary: " + summary);
    }

    @Test
    @DisplayName("happy: classScope on SampleTest returns mixed pass/fail results")
    void happy_classScope_returnsMixedResults() {
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "class");
        scope.put("typeName", "com.example.SampleTest");
        args.put("framework", "junit5");
        args.put("timeoutSeconds", 120);
        ToolResponse r = tool.execute(args);
        assertTrue(r.isSuccess(), "got: " + r.getError());
        // SampleTest: 7 @Test = 4 passing + 1 deliberately failing + 2 @Disabled.
        java.util.Map<String, Object> summary = summaryOf(r);
        assertEquals(7, summary.get("total"), "summary: " + summary);
        assertEquals(4, summary.get("passed"), "summary: " + summary);
        assertEquals(1, summary.get("failed"), "summary: " + summary);
        assertEquals(2, summary.get("skipped"), "summary: " + summary);
        assertEquals(Boolean.TRUE, summary.get("evidenceFinalized"), "summary: " + summary);
    }

    @Test
    @DisplayName("happy: packageScope on com.example collects all tests")
    void happy_packageScope_collectsAllTests() {
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "package");
        scope.put("packageName", "com.example");
        args.put("framework", "junit5");
        args.put("timeoutSeconds", 120);
        ToolResponse r = tool.execute(args);
        assertTrue(r.isSuccess(), "got: " + r.getError());
        // The package holds exactly SampleTest — same totals as class scope.
        java.util.Map<String, Object> summary = summaryOf(r);
        assertEquals(7, summary.get("total"), "summary: " + summary);
        assertEquals(4, summary.get("passed"), "summary: " + summary);
        assertEquals(1, summary.get("failed"), "summary: " + summary);
        assertEquals(2, summary.get("skipped"), "summary: " + summary);
    }

    /** A runtime that is no JvmTestRuntime and runs nothing itself: it records the selection it is asked to run and answers a canned report. */
    private static final class StandInRuntime implements org.jawata.spi.lang.TestRuntime {
        final java.util.List<org.jawata.spi.lang.TestSelection> asked = new java.util.ArrayList<>();

        @Override public java.util.Optional<String> buildAndCheck(String projectName, org.eclipse.core.runtime.IProgressMonitor monitor) {
            throw new AssertionError("the tool must leave the build to the runtime's run");
        }
        @Override public java.util.Optional<String> frameworkFor(String projectName, String requested) {
            return java.util.Optional.of("stand-in-framework");
        }
        @Override public java.nio.file.Path workingFolder(String projectName) {
            throw new AssertionError("the tool must leave the working folder to the runtime's run");
        }
        @Override public java.util.Optional<org.jawata.spi.lang.TestTarget> testAt(java.nio.file.Path file, int line, int column, boolean wantMethod) {
            return java.util.Optional.empty();
        }
        @Override public org.jawata.spi.lang.TestReport run(org.jawata.spi.lang.TestSelection selection, org.eclipse.core.runtime.IProgressMonitor monitor) {
            asked.add(selection);
            return org.jawata.spi.lang.TestReport.of(
                java.util.List.of(new org.jawata.spi.lang.TestRow("a.B#c", org.jawata.spi.lang.TestRow.Outcome.PASSED, 3, "out")),
                "tail", java.util.Map.of("canned", "yes"));
        }
    }

    /** A workspace that holds one project; the tool asks it nothing else for a class scope. */
    private static org.jawata.spi.lang.LoadedWorkspace workspaceOfOneProject() {
        java.util.List<org.jawata.spi.lang.LoadedWorkspace.ProjectInfo> held = java.util.List.of(new org.jawata.spi.lang.LoadedWorkspace.ProjectInfo(
            "p", java.nio.file.Path.of("/tmp/p"), "stand", 1, 1, 1, 0, java.time.Instant.EPOCH, "p"));
        return (org.jawata.spi.lang.LoadedWorkspace) java.lang.reflect.Proxy.newProxyInstance(
            org.jawata.spi.lang.LoadedWorkspace.class.getClassLoader(), new Class<?>[] {org.jawata.spi.lang.LoadedWorkspace.class},
            (proxy, method, args) -> {
                if (method.getName().equals("projects")) {
                    return held;
                }
                throw new UnsupportedOperationException("a stand-in workspace answers only projects(), not " + method.getName());
            });
    }

    @Test
    @DisplayName("a stand-in runtime (no JvmTestRuntime) behind the tool is run through TestRuntime#run, and its rows and details are the answer")
    void aStandInRuntimeRunsThroughTestRuntimeRun() {
        StandInRuntime standIn = new StandInRuntime();
        RunTestsTool standInTool = new RunTestsTool(RunTestsToolTest::workspaceOfOneProject, () -> standIn);
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "class");
        scope.put("typeName", "com.example.SampleTest");

        ToolResponse r = standInTool.execute(args);

        assertTrue(r.isSuccess(), "got: " + r.getError());
        java.util.Map<?, ?> data = (java.util.Map<?, ?>) r.getData();
        assertEquals("yes", data.get("canned"), "the report's details are the answer's: " + data);
        java.util.List<?> rows = (java.util.List<?>) data.get("rows");
        assertNotNull(rows, "the report's rows are in the answer: " + data);
        assertEquals(1, rows.size(), "rows: " + rows);
        assertEquals("a.B#c", ((java.util.Map<?, ?>) rows.get(0)).get("name"), "rows: " + rows);
        assertEquals(1, standIn.asked.size(), "the runtime is asked once");
        assertEquals(java.util.List.of("com.example.SampleTest"), standIn.asked.get(0).classes(), "the class scope is the selection's classes");
        assertTrue(standIn.asked.get(0).packages().isEmpty() && standIn.asked.get(0).methods().isEmpty(), "selection: " + standIn.asked.get(0));
        assertEquals("p", standIn.asked.get(0).projectName(), "the project the run is for");
    }

    @Test
    @DisplayName("the tool calls specFor, rootsOf and runtimeClasspath only on a JvmTestRuntime, and only its coverage, start and mutation members name that type")
    void theToolHoldsNoJvmSpecificCall() throws java.io.IOException {
        java.nio.file.Path file = null;
        for (java.nio.file.Path here = java.nio.file.Path.of("").toAbsolutePath(); here != null; here = here.getParent()) {
            java.nio.file.Path candidate = here.resolve("org.jawata.mcp/src/org/jawata/mcp/tools/RunTestsTool.java");
            if (java.nio.file.Files.isRegularFile(candidate)) {
                file = candidate;
                break;
            }
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(file != null, "the source is not present in this run: the fence is UNPROVEN here, not passing");
        java.util.List<String> lines = java.nio.file.Files.readAllLines(file);
        String text = String.join("\n", lines);

        java.util.Set<String> jvmNames = new java.util.HashSet<>();
        java.util.regex.Matcher jvmDeclared = java.util.regex.Pattern.compile("\\bJvmTestRuntime\\s+(\\w+)\\s*[=;,)]").matcher(text);
        while (jvmDeclared.find()) {
            jvmNames.add(jvmDeclared.group(1));
        }
        java.util.List<String> offences = new java.util.ArrayList<>();
        java.util.regex.Matcher calls = java.util.regex.Pattern.compile("(\\w+)\\.(specFor|rootsOf|runtimeClasspath)\\(").matcher(text);
        while (calls.find()) {
            if (!jvmNames.contains(calls.group(1))) {
                offences.add(calls.group(0) + " is not called on a JvmTestRuntime");
            }
        }
        java.util.regex.Matcher casted = java.util.regex.Pattern.compile("\\)\\s*\\.(specFor|rootsOf|runtimeClasspath)\\(").matcher(text);
        while (casted.find()) {
            offences.add("a call of " + casted.group(1) + " on a cast expression");
        }

        java.util.Set<String> mayNameJvm = java.util.Set.of("handleCoverageImport", "handleCoverageMutation", "launchJvmRun", "jvmOf", "notAJvmRuntime");
        java.util.regex.Pattern header = java.util.regex.Pattern.compile("^    [A-Za-z].*?(\\w+)\\(");
        String member = "";
        for (String line : lines) {
            java.util.regex.Matcher h = header.matcher(line);
            if (h.find() && !line.trim().endsWith(";")) {
                member = h.group(1);
            }
            String code = line.strip();
            if (code.startsWith("*") || code.startsWith("//") || code.startsWith("/*") || code.startsWith("import ")) {
                continue;
            }
            if (code.contains("JvmTestRuntime") && !mayNameJvm.contains(member)) {
                offences.add("the member " + member + " names JvmTestRuntime: " + code);
            }
        }
        assertEquals(java.util.List.of(), offences);
        assertFalse(jvmNames.isEmpty(), "the fence reads nothing if the tool names no JvmTestRuntime at all");
    }

    @Test
    @DisplayName("a test runtime that does not override run answers a refusal that says it does not run tests")
    void aTestRuntimeThatDoesNotOverrideRunAnswersARefusalNamingIt() {
        org.jawata.spi.lang.TestRuntime plain = new org.jawata.spi.lang.TestRuntime() {
            @Override public java.util.Optional<String> buildAndCheck(String projectName, org.eclipse.core.runtime.IProgressMonitor monitor) {
                return java.util.Optional.empty();
            }
            @Override public java.util.Optional<String> frameworkFor(String projectName, String requested) {
                return java.util.Optional.empty();
            }
            @Override public java.nio.file.Path workingFolder(String projectName) {
                return java.nio.file.Path.of("/tmp");
            }
            @Override public java.util.Optional<org.jawata.spi.lang.TestTarget> testAt(java.nio.file.Path file, int line, int column, boolean wantMethod) {
                return java.util.Optional.empty();
            }
        };

        org.jawata.spi.lang.TestReport report = plain.run(
            new org.jawata.spi.lang.TestSelection("p", "auto", java.util.List.of(), java.util.List.of(), java.util.List.of(), 10),
            new org.eclipse.core.runtime.NullProgressMonitor());

        assertNotNull(report, "the default run answers a report");
        assertTrue(report.refusal().isPresent(), "the report refuses: " + report);
        assertTrue(report.refusal().get().contains("does not run tests"), "the refusal names it: " + report.refusal());
        assertTrue(report.rows().isEmpty(), "a refusal carries no rows");
    }

    @Test
    @DisplayName("one Java run of a small fixture class through the tool keeps its summary and failures keys")
    void aJavaRunStillAnswersWhatItAnsweredBefore() {
        ObjectNode args = objectMapper.createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "class");
        scope.put("typeName", "com.example.SampleTest");
        args.put("framework", "junit5");
        args.put("timeoutSeconds", 120);

        ToolResponse r = tool.execute(args);

        assertTrue(r.isSuccess(), "got: " + r.getError());
        java.util.Map<?, ?> data = (java.util.Map<?, ?>) r.getData();
        assertEquals("run_tests", data.get("operation"), "data: " + data.keySet());
        assertEquals(1, data.get("projectsTested"), "data: " + data.keySet());
        assertNotNull(data.get("project"), "data: " + data.keySet());
        assertNotNull(data.get("framework"), "data: " + data.keySet());
        java.util.Map<?, ?> summary = (java.util.Map<?, ?>) data.get("summary");
        assertNotNull(summary, "data: " + data.keySet());
        assertEquals(7, summary.get("total"), "summary: " + summary);
        assertEquals(1, summary.get("failed"), "summary: " + summary);
        java.util.List<?> failures = (java.util.List<?>) data.get("failures");
        assertNotNull(failures, "data: " + data.keySet());
        assertEquals(1, failures.size(), "failures: " + failures);
        assertNotNull(data.get("stdoutTail"), "data: " + data.keySet());
        assertNotNull(data.get("stderrTail"), "data: " + data.keySet());
    }

    /** A provider of a stand-in language: it takes its verdict, paths and anchors from the stand-in language, holds one project, and answers tests only when given a runtime. */
    private static final class StandInProvider implements org.jawata.spi.lang.LanguageProvider {
        private final org.jawata.standin.FakeLanguageProvider fake = new org.jawata.standin.FakeLanguageProvider();
        private final String language;
        private final org.jawata.spi.lang.TestRuntime runtime;

        StandInProvider(String language, org.jawata.spi.lang.TestRuntime runtime) {
            this.language = language;
            this.runtime = runtime;
        }

        @Override public String language() {
            return language;
        }
        @Override public org.jawata.spi.lang.BuildVerdict verdict(org.jawata.spi.lang.ProviderContext context) {
            return fake.verdict(context);
        }
        @Override public org.jawata.spi.lang.ChangePaths paths(org.jawata.spi.lang.ProviderContext context) {
            return fake.paths(context);
        }
        @Override public org.jawata.spi.lang.SymbolAnchors anchors(org.jawata.spi.lang.ProviderContext context) {
            return fake.anchors(context);
        }
        @Override public java.util.Optional<org.jawata.spi.lang.TestRuntime> tests(org.jawata.spi.lang.ProviderContext context) {
            return java.util.Optional.ofNullable(runtime);
        }
        @Override public java.util.Optional<org.jawata.spi.lang.LoadedWorkspace> workspace(org.jawata.spi.lang.ProviderContext context) {
            return java.util.Optional.of(workspaceOfOneProject());
        }
        @Override public java.util.Set<String> sourceExtensions() {
            return java.util.Set.of("x.build");
        }
    }

    @Test
    @DisplayName("a stand-in project that answers tests applies for run_tests through the engine's judge, and run_tests answers its rows through TestRuntime#run")
    void aStandInProjectAnsweringAppliesForRunTestsRunsThroughTestRuntime() throws Exception {
        org.jawata.mcp.engine.EngineStateStandIn.reset();
        try {
            StandInRuntime standIn = new StandInRuntime();
            org.jawata.mcp.engine.EngineWhiteboard board = new org.jawata.mcp.engine.EngineWhiteboard();
            board.bindProvider(new StandInProvider("fake", standIn));
            org.jawata.mcp.engine.ProviderPorts ports = org.jawata.mcp.engine.ProviderPorts.over(board, null);
            org.jawata.mcp.tools.ToolRegistry registry = new org.jawata.mcp.tools.ToolRegistry();
            registry.register(new RunTestsTool(RunTestsToolTest::workspaceOfOneProject, ports.tests(), null, ports.testLanguages()));
            registry.setLanguages(() -> org.jawata.mcp.engine.BoundLanguages.over(board, null));
            ObjectNode args = objectMapper.createObjectNode();
            ObjectNode scope = args.putObject("scope");
            scope.put("kind", "class");
            scope.put("typeName", "a.B");

            ToolResponse r = registry.callTool("run_tests", args);

            assertTrue(r.isSuccess(), "the judge lets run_tests run over a project of a stand-in language that answers tests; got: " + r.getError());
            java.util.Map<?, ?> data = (java.util.Map<?, ?>) r.getData();
            assertEquals("yes", data.get("canned"), "data: " + data);
            assertEquals(1, ((java.util.List<?>) data.get("rows")).size(), "data: " + data);
            assertEquals(1, standIn.asked.size(), "the stand-in's run was asked once");
        } finally {
            org.jawata.mcp.engine.EngineStateStandIn.reset();
        }
    }

    @Test
    @DisplayName("run_tests renders its languages from the providers that answer tests, at each call")
    void runTestsRendersItsLanguagesFromTheProvidersThatAnswerTests() {
        org.jawata.mcp.engine.EngineWhiteboard board = new org.jawata.mcp.engine.EngineWhiteboard();
        board.bindProvider(new StandInProvider("alpha", new StandInRuntime()));
        board.bindProvider(new StandInProvider("beta", null));
        org.jawata.mcp.engine.ProviderPorts ports = org.jawata.mcp.engine.ProviderPorts.over(board, null);
        RunTestsTool rendered = new RunTestsTool(RunTestsToolTest::workspaceOfOneProject, ports.tests(), null, ports.testLanguages());

        assertEquals(java.util.List.of("alpha"), new java.util.ArrayList<>(rendered.languages()), "only the provider that answers tests");
        assertTrue(rendered.routedThroughProviders(), "an empty rendering must refuse, not run everywhere");

        board.bindProvider(new StandInProvider("gamma", new StandInRuntime()));

        assertEquals(java.util.List.of("alpha", "gamma"), new java.util.ArrayList<>(rendered.languages()), "the rendering is read at each call, in board order");
    }

    @Test
    @DisplayName("with no provider answering tests, the judge answers NOT_APPLICABLE for run_tests and its body never runs")
    void aBoardWithNoProviderAnsweringTestsMakesRunTestsNotApplicable() throws Exception {
        org.jawata.mcp.engine.EngineStateStandIn.reset();
        try {
            org.jawata.mcp.engine.EngineWhiteboard board = new org.jawata.mcp.engine.EngineWhiteboard();
            board.bindProvider(new StandInProvider("beta", null));
            org.jawata.mcp.engine.ProviderPorts ports = org.jawata.mcp.engine.ProviderPorts.over(board, null);
            org.jawata.mcp.tools.ToolRegistry registry = new org.jawata.mcp.tools.ToolRegistry();
            registry.register(new RunTestsTool(RunTestsToolTest::workspaceOfOneProject, ports.tests(), null, ports.testLanguages()));
            registry.setLanguages(() -> org.jawata.mcp.engine.BoundLanguages.over(board, null));
            ObjectNode args = objectMapper.createObjectNode();
            ObjectNode scope = args.putObject("scope");
            scope.put("kind", "class");
            scope.put("typeName", "a.B");

            ToolResponse r = registry.callTool("run_tests", args);

            assertFalse(r.isSuccess(), "run_tests refuses where no language answers tests");
            assertEquals("NOT_APPLICABLE", r.getError().getCode(), "got: " + r.getError());
            java.util.Map<?, ?> data = (java.util.Map<?, ?>) r.getData();
            assertNotNull(data, "the refusal carries the judge's data");
            assertEquals("NO_ANSWERING_LANGUAGE", String.valueOf(data.get("reason")),
                "the judge refuses because no language answers run_tests, not because a named language has no project: " + data);
        } finally {
            org.jawata.mcp.engine.EngineStateStandIn.reset();
        }
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> summaryOf(ToolResponse r) {
        java.util.Map<String, Object> data = (java.util.Map<String, Object>) r.getData();
        return (java.util.Map<String, Object>) data.get("summary");
    }
}
