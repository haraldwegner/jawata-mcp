package org.jawata.spi.lang;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** A navigation call refused, with the code, the hint, the reason and the next step the refusal names. */
public final class NavigationRefused extends RuntimeException {

    private final String code;
    private final String hint;
    private final String reason;
    private final Map<String, Object> nextStep;

    /** Stores the code, hint and reason, and a read-only copy of the next step; the message goes to the superclass. */
    public NavigationRefused(String code, String message, String hint, String reason, Map<String, Object> nextStep) {
        super(message);
        this.code = code;
        this.hint = hint;
        this.reason = reason;
        this.nextStep = nextStep == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(nextStep));
    }

    /** The code that names this refusal. */
    public String code() {
        return code;
    }

    /** The hint the refusal gives the caller. */
    public String hint() {
        return hint;
    }

    /** The reason the navigation was refused. */
    public String reason() {
        return reason;
    }

    /** The next step the refusal names, as a read-only map, or null when none was given. */
    public Map<String, Object> nextStep() {
        return nextStep;
    }
}
