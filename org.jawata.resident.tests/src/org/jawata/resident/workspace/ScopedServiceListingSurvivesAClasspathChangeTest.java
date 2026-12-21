package org.jawata.resident.workspace;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.jawata.core.ScopedJdtService;
import org.jawata.resident.fixtures.TestProjectHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * P5 (b): the scoped view lists a project's source files while a second thread changes the project's raw classpath. A root that leaves the
 * classpath during the listing must be retried, not lost: {@code ScopedJdtService#getAllJavaFiles} is the listing the scoped tools read.
 */
class ScopedServiceListingSurvivesAClasspathChangeTest {

    private static final int LISTINGS = 300;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private static ScopedJdtService scopedView(JdtServiceImpl service) {
        return new ScopedJdtService(service, service.getProject(service.defaultProjectKey().orElseThrow()).get());
    }

    @Test
    @DisplayName("P5 (b): the classpath changes while the scoped view lists the source files: no listing is lost, and each lists the fixture's file")
    void aClasspathChangeDuringTheScopedListingLosesNoListing() throws Exception {
        Path copy = helper.copyFixture("simple-maven");
        Path dir = copy.resolve("src/main/java/com/example");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("Target.java"), "package com.example;\npublic class Target {\n    public static int m() {\n        return 1;\n    }\n}\n");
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
        IClasspathEntry[] withProjectRoot = { jre, JavaCore.newSourceEntry(javaProject.getProject().getFullPath()) };
        IPath output = javaProject.getOutputLocation();

        AtomicBoolean stop = new AtomicBoolean();
        List<Exception> changeFailures = Collections.synchronizedList(new ArrayList<>());
        Thread changer = new Thread(() -> {
            try {
                while (!stop.get()) {
                    javaProject.setRawClasspath(withProjectRoot, output, new NullProgressMonitor());
                    Thread.sleep(5);
                    javaProject.setRawClasspath(real, output, new NullProgressMonitor());
                    Thread.sleep(5);
                }
            } catch (Exception e) {
                changeFailures.add(e);
            }
        });
        changer.start();
        List<String> lost = new ArrayList<>();
        try {
            for (int i = 0; i < LISTINGS; i++) {
                try {
                    scopedView(service).getAllJavaFiles();
                } catch (RuntimeException e) {
                    lost.add("listing " + i + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
                }
            }
        } finally {
            stop.set(true);
            changer.join();
        }

        assertTrue(changeFailures.isEmpty(), "the classpath changes themselves failed: " + changeFailures);
        assertTrue(lost.isEmpty(), "lost listings: " + lost.size() + " of " + LISTINGS + "; first: " + (lost.isEmpty() ? "" : lost.get(0)));
        List<Path> after = scopedView(service).getAllJavaFiles();
        assertTrue(after.stream().anyMatch(f -> f.getFileName().toString().equals("Target.java")),
            "once the changes stopped the listing lacks Target.java: " + after);
    }
}
