package org.jawata.core.search;

import org.eclipse.jdt.core.IJavaModelStatusConstants;
import org.eclipse.jdt.core.JavaModelException;

/**
 * 28hb-145: the one retry rule for a listing of a project's roots that fails because a root left the project's classpath while it
 * was read (a classpath change right after a load). Used by SearchService and by JdtServiceImpl; it needs no project to be tested.
 */
public final class ClasspathRaceRetry {

    /** A listing that may fail with a JavaModelException. */
    public interface Listing<T> {
        T list() throws JavaModelException;
    }

    /** The wait between two attempts. */
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private ClasspathRaceRetry() {
    }

    /** The most attempts a listing gets. */
    private static final int ATTEMPTS = 5;

    /** The wait after attempt n is this many milliseconds times n. */
    private static final long WAIT_STEP_MS = 100L;

    /** Runs the listing, waiting on the real clock between attempts. */
    public static <T> T run(Listing<T> listing) throws JavaModelException {
        return run(listing, Thread::sleep);
    }

    /**
     * Runs the listing up to five times. Only a JavaModelException whose status has the code ELEMENT_NOT_ON_CLASSPATH is retried (a
     * root left the project's classpath while the roots were read), and not once the current thread is interrupted. The wait after
     * attempt n is 100 ms times n. A wait that is interrupted sets the interrupt flag again and throws the exception that was
     * caught; after the last attempt that attempt's exception is thrown.
     */
    public static <T> T run(Listing<T> listing, Sleeper sleeper) throws JavaModelException {
        for (int attempt = 1;; attempt++) {
            try {
                return listing.list();
            } catch (JavaModelException e) {
                boolean rootLeftTheClasspath = e.getJavaModelStatus() != null
                    && e.getJavaModelStatus().getCode() == IJavaModelStatusConstants.ELEMENT_NOT_ON_CLASSPATH;
                if (!rootLeftTheClasspath || attempt >= ATTEMPTS || Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                try {
                    sleeper.sleep(WAIT_STEP_MS * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }
}
