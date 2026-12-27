package com.example.broken;

/** The test side: a plain class, no JUnit import, no annotation, not named *Test. */
public class BrokenExercise {

    public void callDeactivate() {
        new Provider().deactivate();
    }
}
