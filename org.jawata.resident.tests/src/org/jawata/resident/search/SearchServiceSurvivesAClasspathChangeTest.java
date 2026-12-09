package org.jawata.resident.search;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.IJavaSearchScope;
import org.eclipse.jdt.core.search.SearchEngine;
import org.eclipse.jdt.core.search.SearchParticipant;
import org.eclipse.jdt.core.search.SearchPattern;
import org.eclipse.jdt.core.search.SearchRequestor;
import org.jawata.core.search.SearchService;
import org.jawata.resident.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 28h-bugfixes row 28hb-140: the release run of 6be686f8 failed SearchServiceSkipsFailingFileTest once with
 * "&lt;project root&gt; ... is not on its project's build path" (JDT code 1006). When the engine throws, the search lists the
 * project's source units, and that listing read the roots and then opened them with nothing between: a classpath change
 * in between (a root that left the classpath) failed the whole reference search. Here a second thread changes the
 * project's classpath again and again while the searches run.
 */
class SearchServiceSurvivesAClasspathChangeTest {

    private static final int SEARCHES = 1000;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @Test
    @DisplayName("28hb-140: the classpath changes while the source units are listed: the search is not lost to a 'not on its build path' error")
    void aRootLeavingTheClasspathDuringTheListingDoesNotFailTheSearch() throws Exception {
        Path copy = helper.copyFixture("simple-maven");
        Path dir = copy.resolve("src/main/java/com/example");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("Target.java"), "package com.example;\npublic class Target {\n    public static int m() {\n        return 1;\n    }\n}\n");
        for (String name : List.of("A", "B", "Bad")) {
            Files.writeString(dir.resolve(name + ".java"),
                "package com.example;\npublic class " + name + " {\n    public int use() {\n        return Target.m();\n    }\n}\n");
        }
        JdtServiceImpl service = helper.disposeAfter(new JdtServiceImpl());
        service.loadProject(copy);
        IJavaProject javaProject = service.getJavaProject();
        IClasspathEntry[] real = javaProject.getRawClasspath();
        IClasspathEntry jre = null;
        for (IClasspathEntry entry : real) {
            if (entry.getEntryKind() == IClasspathEntry.CPE_CONTAINER) {
                jre = entry;
            }
        }
        // the shape a project has before its own classpath is set: the project root is its one source root
        IClasspathEntry[] withProjectRoot = { jre, JavaCore.newSourceEntry(javaProject.getProject().getFullPath()) };
        IPath output = javaProject.getOutputLocation();
        IMethod target = javaProject.findType("com.example.Target").getMethod("m", new String[0]);
        SearchEngine failing = new SearchEngine() {
            @Override
            public void search(SearchPattern pattern, SearchParticipant[] participants, IJavaSearchScope scope,
                    SearchRequestor requestor, IProgressMonitor monitor) throws CoreException {
                throw new UnsupportedOperationException("stand-in: the engine fails on a file of this scope");
            }
        };

        AtomicBoolean stop = new AtomicBoolean();
        List<Exception> changeFailures = Collections.synchronizedList(new ArrayList<>());
        Thread changer = new Thread(() -> {
            try {
                while (!stop.get()) {
                    javaProject.setRawClasspath(withProjectRoot, output, new NullProgressMonitor());
                    javaProject.setRawClasspath(real, output, new NullProgressMonitor());
                }
            } catch (Exception e) {
                changeFailures.add(e);
            }
        });
        changer.start();
        List<String> lost = new ArrayList<>();
        try {
            for (int i = 0; i < SEARCHES; i++) {
                try {
                    new SearchService(javaProject, failing).searchReferences(target, IJavaSearchConstants.REFERENCES, 100);
                } catch (CoreException e) {
                    // the message and the first frames, so a lost search says where the race reached it
                    StringBuilder where = new StringBuilder(e.getMessage());
                    StackTraceElement[] frames = e.getStackTrace();
                    for (int frame = 0; frame < Math.min(24, frames.length); frame++) {
                        where.append(frame == 0 ? " — thrown at " : " < ").append(frames[frame]);
                    }
                    lost.add(where.toString());
                } catch (UnsupportedOperationException e) {
                    // a listing that found no unit at that moment rethrows the engine's own failure: not the case under test
                }
            }
        } finally {
            stop.set(true);
            changer.join();
        }

        assertTrue(changeFailures.isEmpty(), "the classpath changes themselves failed: " + changeFailures);
        assertTrue(lost.isEmpty(), () -> lost.size() + " of " + SEARCHES + " searches were lost to a classpath error, the first: " + lost.get(0));
    }
}
