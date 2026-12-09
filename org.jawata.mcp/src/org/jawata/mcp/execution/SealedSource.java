package org.jawata.mcp.execution;

import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * Where the engine's sealed seat files are read from (K8). Production reads them from the OSGi bundle that holds a class
 * ({@link #bundleOf}); a plain JVM with no bundle, such as the forked runner of {@code run_tests}, hands in a folder of seat files instead
 * ({@link #folder}). The seats a source holds are read with {@link SeatFiles#sealed(SealedSource)}.
 */
public final class SealedSource {

    private final Supplier<SeatFiles.Listing> reads;

    private SealedSource(Supplier<SeatFiles.Listing> reads) {
        this.reads = reads;
    }

    /**
     * The seats sealed in the bundle that holds {@code owner}: the engine's own source, read through the framework and never extracted.
     *
     * @param owner a class of the bundle
     * @return the source
     */
    public static SealedSource bundleOf(Class<?> owner) {
        return new SealedSource(() -> SeatFiles.sealed(owner));
    }

    /**
     * A folder of seat files standing in for the engine bundle's sealed seats.
     *
     * @param folder the folder
     * @return the source
     */
    public static SealedSource folder(Path folder) {
        return new SealedSource(() -> SeatFiles.read(folder));
    }

    /** The seats this source holds, read now. */
    SeatFiles.Listing listing() {
        return reads.get();
    }
}
