package org.jawata.resident.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaModelStatusConstants;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.JavaModelException;
import org.jawata.core.LoadedProject;
import org.jawata.core.SourceListingException;
import org.jawata.resident.fixtures.TestProjectHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * 28hb-89 (M5b): listing a project's Java files starts again from the roots it holds now when a source root left the
 * classpath while it was read (4.6.32). The race is made on the real project: the first read of the roots hands out the
 * roots the project held, then takes its test source folder off the real raw classpath, so JDT itself answers
 * "is not on its build path" (ELEMENT_NOT_ON_CLASSPATH) when the listing opens that root.
 */
class AProjectListingRetriesWhenARootLeavesTheClasspathTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private String key;
    private LoadedProject loaded;
    private List<Path> wholeList;

    @BeforeEach
    void setUp() throws Exception {
        service = helper.loadProject("simple-maven");
        key = service.defaultProjectKey().orElseThrow();
        loaded = service.getProject(key).orElseThrow();
        wholeList = service.getAllJavaFiles();
        // a listed path is in the system's own spelling, with backslashes on Windows
        assertTrue(wholeList.stream().anyMatch(p -> p.toString().replace('\\', '/').contains("src/test/java")),
            "the fixture must hold a second source root with files: " + wholeList.size() + " files listed");
    }

    @Test
    @DisplayName("a root that leaves the classpath on the first read, and is back on the next: the whole list, no exception")
    void aRootThatLeavesOnceGivesTheWholeList() throws Exception {
        RootsReader reader = installReaderThatLosesTheTestRoot(1);
        try {
            List<Path> listed = service.getAllJavaFiles();

            assertEquals(2, reader.reads.get(), "the listing must have started again exactly once");
            assertEquals(new TreeSet<>(wholeList), new TreeSet<>(listed),
                "the listing after the retry must hold every file of the project");
            assertEquals(wholeList.size(), listed.size(), "no file may be listed twice: " + listed);
        } finally {
            reader.putTheRootBack();
        }
    }

    @Test
    @DisplayName("a root that keeps leaving the classpath: SourceListingException naming the project after 5 reads, no partial list")
    void aRootThatKeepsLeavingFailsAfterFiveReads() throws Exception {
        RootsReader reader = installReaderThatLosesTheTestRoot(Integer.MAX_VALUE);
        try {
            SourceListingException failure = assertThrows(SourceListingException.class, service::getAllJavaFiles);

            assertEquals(5, reader.reads.get(), "the listing is tried 5 times, then it fails");
            assertEquals(loaded.javaProject().getElementName(), failure.projectName());
            assertTrue(failure.getMessage().contains(failure.projectName()), failure.getMessage());
            assertTrue(failure.getCause() instanceof JavaModelException, "cause: " + failure.getCause());
            assertEquals(IJavaModelStatusConstants.ELEMENT_NOT_ON_CLASSPATH,
                ((JavaModelException) failure.getCause()).getJavaModelStatus().getCode());
        } finally {
            reader.putTheRootBack();
        }
    }

    @Test
    @DisplayName("any other failure of the Java model is thrown at once, on the first read")
    void anyOtherFailureIsThrownOnTheFirstRead() throws Exception {
        JavaModelException other = new JavaModelException(
            new org.eclipse.jdt.internal.core.JavaModelStatus(IJavaModelStatusConstants.ELEMENT_DOES_NOT_EXIST, loaded.javaProject()));
        RootsReader reader = new RootsReader(loaded.javaProject(), 0, other);
        install(reader);

        SourceListingException failure = assertThrows(SourceListingException.class, service::getAllJavaFiles);

        assertEquals(1, reader.reads.get(), "a failure that is not 'left the classpath' is not tried again");
        assertSame(other, failure.getCause());
        assertEquals(IJavaModelStatusConstants.ELEMENT_DOES_NOT_EXIST,
            ((JavaModelException) failure.getCause()).getJavaModelStatus().getCode());
    }

    private RootsReader installReaderThatLosesTheTestRoot(int failingReads) throws JavaModelException {
        RootsReader reader = new RootsReader(loaded.javaProject(), failingReads, null);
        install(reader);
        return reader;
    }

    /** The service reads its projects from this map; the entry now answers through the delegating project. */
    @SuppressWarnings("unchecked")
    private void install(RootsReader reader) {
        try {
            java.lang.reflect.Field field = JdtServiceImpl.class.getDeclaredField("projectsByKey");
            field.setAccessible(true);
            Map<String, LoadedProject> projects = (Map<String, LoadedProject>) field.get(service);
            IJavaProject delegating = (IJavaProject) Proxy.newProxyInstance(
                IJavaProject.class.getClassLoader(), new Class<?>[] {IJavaProject.class}, reader);
            projects.put(key, new LoadedProject(loaded.projectKey(), loaded.projectRoot(), delegating,
                loaded.searchService(), loaded.pathUtils(), loaded.loadedAt(), loaded.sourceFileCount(),
                loaded.packageCount(), loaded.packages(), loaded.buildSystem(), loaded.unresolved(),
                loaded.resourceRoots()));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not hand the service the delegating project", e);
        }
    }

    /**
     * The real project, with its reads of the package roots counted. A failing read hands out the roots the project held
     * before and, the first time, takes the test source folder off its real raw classpath: opening that root then fails
     * in JDT's own words. The first read after the failing ones puts the folder back on the classpath.
     */
    private static final class RootsReader implements InvocationHandler {
        final AtomicInteger reads = new AtomicInteger();
        private final IJavaProject real;
        private final int failingReads;
        private final JavaModelException otherFailure;
        private IClasspathEntry[] originalClasspath;
        private IPackageFragmentRoot[] staleRoots;

        RootsReader(IJavaProject real, int failingReads, JavaModelException otherFailure) {
            this.real = real;
            this.failingReads = failingReads;
            this.otherFailure = otherFailure;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getName().equals("getPackageFragmentRoots") && method.getParameterCount() == 0) {
                int read = reads.incrementAndGet();
                if (otherFailure != null) {
                    throw otherFailure;
                }
                if (read <= failingReads) {
                    if (staleRoots == null) {
                        staleRoots = real.getPackageFragmentRoots();
                        takeTheTestRootOffTheClasspath();
                    }
                    return staleRoots;
                }
                putTheRootBack();
                return real.getPackageFragmentRoots();
            }
            try {
                return method.invoke(real, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private void takeTheTestRootOffTheClasspath() throws JavaModelException {
            originalClasspath = real.getRawClasspath();
            List<IClasspathEntry> kept = new ArrayList<>();
            for (IClasspathEntry entry : originalClasspath) {
                boolean testRoot = entry.getEntryKind() == IClasspathEntry.CPE_SOURCE
                    && entry.getPath().toString().endsWith("src-test-java");
                if (!testRoot) {
                    kept.add(entry);
                }
            }
            assertFalse(kept.size() == originalClasspath.length, "no src/test/java entry on the classpath: "
                + Arrays.toString(originalClasspath));
            real.setRawClasspath(kept.toArray(new IClasspathEntry[0]), new NullProgressMonitor());
        }

        void putTheRootBack() throws JavaModelException {
            if (originalClasspath != null) {
                real.setRawClasspath(originalClasspath, new NullProgressMonitor());
                originalClasspath = null;
            }
        }
    }
}
