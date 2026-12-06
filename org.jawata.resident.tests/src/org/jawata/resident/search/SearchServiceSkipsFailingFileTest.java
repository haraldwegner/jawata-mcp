package org.jawata.resident.search;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.IJavaSearchScope;
import org.eclipse.jdt.core.search.SearchEngine;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jdt.core.search.SearchParticipant;
import org.eclipse.jdt.core.search.SearchPattern;
import org.eclipse.jdt.core.search.SearchRequestor;
import org.jawata.core.search.ReferenceSearch;
import org.jawata.core.search.SearchService;
import org.jawata.resident.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 28h-bugfixes row z145: JDT's engine can throw on ONE file of the loaded projects (an intersection type in a
 * call's inferred type), and the whole reference search was lost. The guard keeps every other match and names the
 * failing file. The failure is made on demand by a stand-in engine that throws for every scope that encloses a
 * chosen source unit, because the real trigger file could not be reproduced.
 */
class SearchServiceSkipsFailingFileTest {

    private static final String BOUND_NOTE = "(not searched: bound of 400 searches reached)";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private IJavaProject javaProject;

    /** The engine of these tests: counts its calls and throws for a scope that satisfies the given predicate. */
    private static final class FailingEngine extends SearchEngine {
        private final Predicate<IJavaSearchScope> failsOn;
        final AtomicInteger calls = new AtomicInteger();

        FailingEngine(Predicate<IJavaSearchScope> failsOn) {
            this.failsOn = failsOn;
        }

        @Override
        public void search(SearchPattern pattern, SearchParticipant[] participants, IJavaSearchScope scope,
                SearchRequestor requestor, IProgressMonitor monitor) throws CoreException {
            calls.incrementAndGet();
            if (failsOn.test(scope)) {
                throw new UnsupportedOperationException("stand-in: the engine fails on a file of this scope");
            }
            super.search(pattern, participants, scope, requestor, monitor);
        }
    }

    /** A copy of simple-maven with Target#m, its callers A, B and (when asked) Bad, and extra trivial classes, loaded. */
    private void load(boolean withBad, int extraClasses) throws Exception {
        Path copy = helper.copyFixture("simple-maven");
        Path dir = copy.resolve("src/main/java/com/example");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("Target.java"), "package com.example;\npublic class Target {\n    public static int m() {\n        return 1;\n    }\n}\n");
        for (String name : withBad ? List.of("A", "B", "Bad") : List.of("A", "B")) {
            Files.writeString(dir.resolve(name + ".java"),
                "package com.example;\npublic class " + name + " {\n    public int use() {\n        return Target.m();\n    }\n}\n");
        }
        for (int i = 0; i < extraClasses; i++) {
            String name = String.format("D%03d", i);
            Files.writeString(dir.resolve(name + ".java"), "package com.example;\nclass " + name + " {}\n");
        }
        JdtServiceImpl service = helper.disposeAfter(new JdtServiceImpl());
        service.loadProject(copy);
        javaProject = service.getJavaProject();
    }

    private IMethod targetM() throws Exception {
        return javaProject.findType("com.example.Target").getMethod("m", new String[0]);
    }

    private List<ICompilationUnit> sourceUnits() throws Exception {
        List<ICompilationUnit> units = new ArrayList<>();
        for (IPackageFragmentRoot root : javaProject.getPackageFragmentRoots()) {
            if (root.getKind() == IPackageFragmentRoot.K_SOURCE) {
                for (IJavaElement child : root.getChildren()) {
                    units.addAll(Arrays.asList(((IPackageFragment) child).getCompilationUnits()));
                }
            }
        }
        return units;
    }

    private Predicate<IJavaSearchScope> enclosesAnySourceUnit() throws Exception {
        List<ICompilationUnit> units = sourceUnits();
        return scope -> units.stream().anyMatch(unit -> scope.encloses(unit.getPath().toString()));
    }

    private static List<String> filesOf(List<SearchMatch> matches) {
        return matches.stream()
            .map(match -> ((IJavaElement) match.getElement()).getAncestor(IJavaElement.COMPILATION_UNIT).getElementName())
            .sorted().toList();
    }

    @Test
    @DisplayName("z145 (1): the engine fails on Bad.java: the matches of A and B are kept and Bad.java is named")
    void aFailingFileIsNamedAndTheOtherMatchesAreKept() throws Exception {
        load(true, 0);
        String badPath = javaProject.findType("com.example.Bad").getCompilationUnit().getPath().toString();
        FailingEngine engine = new FailingEngine(scope -> scope.encloses(badPath));

        ReferenceSearch answer = new SearchService(javaProject, engine)
            .searchReferences(targetM(), IJavaSearchConstants.REFERENCES, 100);

        assertEquals(List.of("A.java", "B.java"), filesOf(answer.matches()), "the uses in A and B, none in Bad");
        assertEquals(1, answer.skippedFiles().size(), "one file skipped: " + answer.skippedFiles());
        assertTrue(answer.skippedFiles().get(0).endsWith("com/example/Bad.java"), answer.skippedFiles().get(0));
    }

    @Test
    @DisplayName("z145 (2): the engine never fails: nothing is skipped and the matches are those of the plain service")
    void aSearchThatAnswersSkipsNothing() throws Exception {
        load(true, 0);
        FailingEngine engine = new FailingEngine(scope -> false);

        ReferenceSearch answer = new SearchService(javaProject, engine)
            .searchReferences(targetM(), IJavaSearchConstants.REFERENCES, 100);

        assertTrue(answer.skippedFiles().isEmpty(), "nothing skipped: " + answer.skippedFiles());
        assertEquals(1, engine.calls.get(), "an answering search is one engine call, no bisection");
        assertEquals(List.of("A.java", "B.java", "Bad.java"), filesOf(answer.matches()));
        assertEquals(filesOf(new SearchService(javaProject)
            .searchReferences(targetM(), IJavaSearchConstants.REFERENCES, 100).matches()), filesOf(answer.matches()));
    }

    @Test
    @DisplayName("z145 (3): the engine fails on every source unit: no match, no exception, every unit named")
    void everyFailingFileIsNamed() throws Exception {
        load(true, 0);
        FailingEngine engine = new FailingEngine(enclosesAnySourceUnit());

        ReferenceSearch answer = new SearchService(javaProject, engine)
            .searchReferences(targetM(), IJavaSearchConstants.REFERENCES, 100);

        Set<String> expected = new TreeSet<>();
        for (ICompilationUnit unit : sourceUnits()) {
            expected.add(unit.getPath().toString());
        }
        assertTrue(answer.matches().isEmpty(), "no unit answered: " + answer.matches());
        assertEquals(expected.size(), answer.skippedFiles().size(), "one entry per source unit: " + answer.skippedFiles());
        assertEquals(expected, new TreeSet<>(answer.skippedFiles()));
    }

    @Test
    @DisplayName("z145 (5): the bisection is bounded at 400 searches, and the rest is named as not searched")
    void theBisectionStopsAtItsBound() throws Exception {
        load(false, 210);
        FailingEngine engine = new FailingEngine(enclosesAnySourceUnit());

        ReferenceSearch answer = new SearchService(javaProject, engine)
            .searchReferences(targetM(), IJavaSearchConstants.REFERENCES, 100);

        assertTrue(answer.skippedFiles().stream().anyMatch(entry -> entry.endsWith(BOUND_NOTE)),
            "an entry says the bound was reached: " + answer.skippedFiles());
        assertTrue(engine.calls.get() <= 401, "at most 1 + 400 engine calls, was " + engine.calls.get());
    }
}
