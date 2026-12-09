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

    /** As {@link #runWithLastResort(Listing, Listing, Sleeper)}, waiting on the real clock between attempts. */
    public static <T> T runWithLastResort(Listing<T> listing, Listing<T> lastResort) throws JavaModelException {
        return runWithLastResort(listing, lastResort, Thread::sleep);
    }

    /**
     * 28hb-140: runs the listing as {@link #run(Listing, Sleeper)} does; when every attempt failed because a root left the
     * classpath, lists the last resort once and answers that instead of the failure. Five races in a row mean the classpath keeps
     * changing, and no number of attempts is sure to win; the last resort is a listing that cannot lose that race (it leaves out
     * a root that is no longer on the classpath). Any other failure, and a failure on an interrupted thread, is thrown as before.
     */
    public static <T> T runWithLastResort(Listing<T> listing, Listing<T> lastResort, Sleeper sleeper) throws JavaModelException {
        try {
            return run(listing, sleeper);
        } catch (JavaModelException e) {
            if (!rootLeftTheClasspath(e) || Thread.currentThread().isInterrupted()) {
                throw e;
            }
            return lastResort.list();
        }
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
                boolean rootLeftTheClasspath = rootLeftTheClasspath(e);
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

    /** Whether the failure is a root that left the project's classpath while it was read (status code ELEMENT_NOT_ON_CLASSPATH). */
    public static boolean rootLeftTheClasspath(JavaModelException e) {
        return e.getJavaModelStatus() != null
            && e.getJavaModelStatus().getCode() == IJavaModelStatusConstants.ELEMENT_NOT_ON_CLASSPATH;
    }
}
