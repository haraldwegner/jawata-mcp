package org.jawata.core.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Status;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaModelStatus;
import org.eclipse.jdt.core.IJavaModelStatusConstants;
import org.eclipse.jdt.core.JavaModelException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-145: the one retry rule for a listing that fails because a root left the project's classpath while it was read. It needs no
 * project: the listing is a lambda, the wait is a recording sleeper, and the exceptions are built here.
 */
class ClasspathRaceRetryTest {

    /** A status of the Java model with a chosen code, so a JavaModelException can carry it. */
    private static final class CodedStatus extends Status implements IJavaModelStatus {
        CodedStatus(int code) {
            super(Status.ERROR, "test", code, "code " + code, null);
        }

        @Override
        public IJavaElement[] getElements() {
            return new IJavaElement[0];
        }

        @Override
        public IPath getPath() {
            return null;
        }

        @Override
        public String getString() {
            return getMessage();
        }

        @Override
        public boolean isDoesNotExist() {
            return false;
        }
    }

    private static JavaModelException withCode(int code) {
        return new JavaModelException(new CoreException(new CodedStatus(code)));
    }

    private static JavaModelException rootLeftTheClasspath() {
        return withCode(IJavaModelStatusConstants.ELEMENT_NOT_ON_CLASSPATH);
    }

    /** An exception whose status is not a status of the Java model, so getJavaModelStatus() answers null. */
    private static JavaModelException withoutStatus() {
        return new JavaModelException(new CoreException(new Status(Status.ERROR, "test", "no model status")));
    }

    @Test
    @DisplayName("a thread that is interrupted when the first attempt fails gets no second attempt, and its interrupt flag stays set")
    void anInterruptedThreadGetsNoFurtherAttempt() {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> waits = new ArrayList<>();
        JavaModelException first = rootLeftTheClasspath();
        Thread.currentThread().interrupt();
        try {
            JavaModelException thrown = assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.run(() -> {
                attempts.incrementAndGet();
                throw first;
            }, waits::add));
            assertSame(first, thrown);
            assertEquals(1, attempts.get());
            assertTrue(waits.isEmpty());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("between five failing attempts the rule waits 100, 200, 300 and 400 ms, and the listing ran five times")
    void theWaitIs100MsTimesTheAttempt() {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> waits = new ArrayList<>();

        assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.run(() -> {
            attempts.incrementAndGet();
            throw rootLeftTheClasspath();
        }, waits::add));

        assertEquals(5, attempts.get());
        assertEquals(List.of(100L, 200L, 300L, 400L), waits);
    }

    @Test
    @DisplayName("an exception with no model status is thrown at once, after one attempt and no wait")
    void anExceptionWithoutAStatusIsNotRetried() {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> waits = new ArrayList<>();
        JavaModelException failure = withoutStatus();

        JavaModelException thrown = assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.run(() -> {
            attempts.incrementAndGet();
            throw failure;
        }, waits::add));

        assertSame(failure, thrown);
        assertEquals(1, attempts.get());
        assertTrue(waits.isEmpty());
    }

    @Test
    @DisplayName("an exception whose status code is another than ELEMENT_NOT_ON_CLASSPATH is thrown at once, after one attempt and no wait")
    void anExceptionWithAnotherCodeIsNotRetried() {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> waits = new ArrayList<>();
        JavaModelException failure = withCode(IJavaModelStatusConstants.ELEMENT_DOES_NOT_EXIST);

        JavaModelException thrown = assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.run(() -> {
            attempts.incrementAndGet();
            throw failure;
        }, waits::add));

        assertSame(failure, thrown);
        assertEquals(1, attempts.get());
        assertTrue(waits.isEmpty());
    }

    @Test
    @DisplayName("after five failures the exception of the fifth attempt is the one thrown")
    void afterFiveFailuresTheLastExceptionIsThrown() {
        AtomicInteger attempts = new AtomicInteger();
        List<JavaModelException> thrownByTheListing = new ArrayList<>();

        JavaModelException thrown = assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.run(() -> {
            attempts.incrementAndGet();
            JavaModelException failure = rootLeftTheClasspath();
            thrownByTheListing.add(failure);
            throw failure;
        }, millis -> { }));

        assertEquals(5, attempts.get());
        assertSame(thrownByTheListing.get(4), thrown);
    }

    @Test
    @DisplayName("a listing that fails twice and then answers gives the answer of the third attempt, after waits of 100 and 200 ms")
    void successOnALaterAttemptReturnsItsValue() throws JavaModelException {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> waits = new ArrayList<>();

        String answer = ClasspathRaceRetry.run(() -> {
            int attempt = attempts.incrementAndGet();
            if (attempt < 3) {
                throw rootLeftTheClasspath();
            }
            return "listed on attempt " + attempt;
        }, waits::add);

        assertEquals("listed on attempt 3", answer);
        assertEquals(List.of(100L, 200L), waits);
    }

    @Test
    @DisplayName("28hb-140: when all five attempts fail because a root left the classpath, the last resort is listed once and its answer is returned")
    void afterFiveRaceFailuresTheLastResortAnswers() throws JavaModelException {
        AtomicInteger attempts = new AtomicInteger();
        AtomicInteger lastResorts = new AtomicInteger();

        String answer = ClasspathRaceRetry.runWithLastResort(() -> {
            attempts.incrementAndGet();
            throw rootLeftTheClasspath();
        }, () -> "the roots still on the classpath, listing " + lastResorts.incrementAndGet(), millis -> { });

        assertEquals(5, attempts.get());
        assertEquals("the roots still on the classpath, listing 1", answer);
    }

    @Test
    @DisplayName("28hb-140: a failure with another code is thrown at once and the last resort is not listed")
    void anotherCodeNeverReachesTheLastResort() {
        AtomicInteger lastResorts = new AtomicInteger();
        JavaModelException failure = withCode(IJavaModelStatusConstants.ELEMENT_DOES_NOT_EXIST);

        JavaModelException thrown = assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.runWithLastResort(() -> {
            throw failure;
        }, () -> "last resort " + lastResorts.incrementAndGet(), millis -> { }));

        assertSame(failure, thrown);
        assertEquals(0, lastResorts.get());
    }

    @Test
    @DisplayName("28hb-140: a listing that answers on its third attempt is returned and the last resort is not listed")
    void anAnsweringListingNeverReachesTheLastResort() throws JavaModelException {
        AtomicInteger attempts = new AtomicInteger();
        AtomicInteger lastResorts = new AtomicInteger();

        String answer = ClasspathRaceRetry.runWithLastResort(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw rootLeftTheClasspath();
            }
            return "whole listing";
        }, () -> "last resort " + lastResorts.incrementAndGet(), millis -> { });

        assertEquals("whole listing", answer);
        assertEquals(0, lastResorts.get());
    }

    @Test
    @DisplayName("28hb-140: an interrupted wait throws the original exception, keeps the flag set and does not list the last resort")
    void anInterruptedWaitNeverReachesTheLastResort() {
        AtomicInteger lastResorts = new AtomicInteger();
        JavaModelException first = rootLeftTheClasspath();
        try {
            JavaModelException thrown = assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.runWithLastResort(() -> {
                throw first;
            }, () -> "last resort " + lastResorts.incrementAndGet(), millis -> {
                throw new InterruptedException("test");
            }));

            assertSame(first, thrown);
            assertEquals(0, lastResorts.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("a wait that is interrupted ends the retrying: the original exception is thrown and the interrupt flag is set")
    void anInterruptedWaitThrowsTheOriginalAndKeepsTheFlag() {
        AtomicInteger attempts = new AtomicInteger();
        JavaModelException first = rootLeftTheClasspath();
        try {
            JavaModelException thrown = assertThrows(JavaModelException.class, () -> ClasspathRaceRetry.run(() -> {
                attempts.incrementAndGet();
                throw first;
            }, millis -> {
                throw new InterruptedException("test");
            }));

            assertSame(first, thrown);
            assertEquals(1, attempts.get());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
