package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleReference;

/**
 * The sealed-seat source seam (K8): the engine reads its sealed seats from the OSGi bundle that holds a class, and a test hands in a folder
 * instead. Both answer through {@link SeatFiles#sealed(SealedSource)}; the bundle's answer, which production uses, keeps its meaning.
 *
 * <p>A class loader that is a {@link BundleReference} makes {@code FrameworkUtil.getBundle} answer the bundle the test gives it, so the bundle
 * path runs in a plain JVM as well as in the framework.</p>
 */
class SealedSourceTest {

    @TempDir
    Path folder;

    /** A marker class the bundle loader defines itself, so its class loader is the bundle's. */
    static final class Marker {
    }

    /** A loader that is the bundle of the one class it defines. */
    private static final class BundleLoader extends ClassLoader implements BundleReference {

        private final Bundle bundle;

        BundleLoader(Bundle bundle) {
            super(SealedSourceTest.class.getClassLoader());
            this.bundle = bundle;
        }

        @Override
        public Bundle getBundle() {
            return bundle;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(Marker.class.getName())) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try (InputStream bytes = Marker.class.getResourceAsStream("SealedSourceTest$Marker.class")) {
                    byte[] code = bytes.readAllBytes();
                    return defineClass(name, code, 0, code.length);
                } catch (IOException unreadable) {
                    throw new ClassNotFoundException(name, unreadable);
                }
            }
        }
    }

    /** A class of a bundle whose {@code findEntries} answers what {@code entries} makes of the folder and the pattern. */
    private static Class<?> classOfABundleFinding(Function<String, List<URL>> entries) throws ClassNotFoundException {
        Bundle bundle = (Bundle) Proxy.newProxyInstance(Bundle.class.getClassLoader(), new Class<?>[] {Bundle.class}, (proxy, method, args) -> {
            if (method.getName().equals("findEntries")) {
                List<URL> found = entries.apply((String) args[0]);
                return found == null ? null : Collections.enumeration(found);
            }
            throw new UnsupportedOperationException(method.getName());
        });
        return new BundleLoader(bundle).loadClass(Marker.class.getName());
    }

    @Test
    @DisplayName("K8: a folder stands in for the bundle: its seat files are answered by their name, sorted by file name")
    void aFolderStandsInForTheBundle() throws IOException {
        Files.writeString(folder.resolve("pm.md"), "---\nname: pm\n---\nthe pm\n");
        Files.writeString(folder.resolve("cataloguer.md"), "---\nname: cataloguer\n---\nthe cataloguer\n");
        Files.writeString(folder.resolve("notes.txt"), "not a seat");

        SeatFiles.Listing listing = SeatFiles.sealed(SealedSource.folder(folder));

        assertEquals(List.of("cataloguer", "pm"), listing.seats().stream().map(SeatFiles.SeatFile::name).toList());
        assertEquals(List.of(), listing.unreadable());
    }

    @Test
    @DisplayName("K8: the bundle's source answers the seats the bundle finds in its seats folder, named by their name and sorted by file name")
    void theBundleSourceAnswersTheSeatsTheBundleFinds() throws Exception {
        Path pm = Files.writeString(folder.resolve("pm.md"), "---\nname: pm\n---\nthe pm\n");
        Path cataloguer = Files.writeString(folder.resolve("cataloguer.md"), "---\nname: cataloguer\n---\nthe cataloguer\n");
        Class<?> owner = classOfABundleFinding(where -> where.equals("seats") ? List.of(toUrl(pm), toUrl(cataloguer)) : null);

        SeatFiles.Listing listing = SeatFiles.sealed(SealedSource.bundleOf(owner));

        assertEquals(List.of("cataloguer", "pm"), listing.seats().stream().map(SeatFiles.SeatFile::name).toList());
        assertEquals(List.of(), listing.unreadable());
    }

    @Test
    @DisplayName("K8, 25b: a bundle with no seats folder has no sealed seats, an answer and not a failure, through the bundle's source")
    void aBundleWithNoSeatsFolderAnswersNoSeatsThroughItsSource() throws Exception {
        Class<?> owner = classOfABundleFinding(where -> null);

        SeatFiles.Listing listing = SeatFiles.sealed(SealedSource.bundleOf(owner));

        assertEquals(List.of(), listing.seats());
        assertEquals(List.of(), listing.unreadable());
    }

    private static URL toUrl(Path file) {
        try {
            return file.toUri().toURL();
        } catch (java.net.MalformedURLException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
