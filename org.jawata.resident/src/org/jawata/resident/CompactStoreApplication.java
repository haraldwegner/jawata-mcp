package org.jawata.resident;

import java.io.IOException;

import org.eclipse.equinox.app.IApplication;
import org.eclipse.equinox.app.IApplicationContext;
import org.jawata.mcp.knowledge.StoreCompaction;

/**
 * The one-shot compaction of the shared knowledge store as an Equinox application (id {@code org.jawata.mcp.compactStore}),
 * started by {@code java -jar jawata.jar --compact-store}. It runs {@link StoreCompaction#run} with the settings the engine
 * uses for its shared store, prints the {@code COMPACT} lines on stdout and answers the exit code of the run as the
 * application result. The end of its stdin cancels the run, so a caller that closes the pipe stops the compaction.
 */
public class CompactStoreApplication implements IApplication {

    private volatile StoreCompaction compaction;

    @Override
    public Object start(IApplicationContext context) throws Exception {
        StoreCompaction run = StoreCompaction.fromSettings();
        compaction = run;
        Thread watcher = new Thread(() -> {
            try {
                while (System.in.read() >= 0) {
                    // the caller sends nothing; anything read is dropped
                }
            } catch (IOException e) {
                // an unreadable stdin ends like its end
            }
            run.cancel();
        }, "compact-store-stdin-watcher");
        watcher.setDaemon(true);
        watcher.start();
        return Integer.valueOf(run.run(System.out));
    }

    @Override
    public void stop() {
        StoreCompaction run = compaction;
        if (run != null) {
            run.cancel();
        }
    }
}
