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

    public NavigationRefused(String code, String message, String hint, String reason, Map<String, Object> nextStep) {
        super(message);
        this.code = code;
        this.hint = hint;
        this.reason = reason;
        this.nextStep = nextStep == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(nextStep));
    }

    public String code() {
        return code;
    }

    public String hint() {
        return hint;
    }

    public String reason() {
        return reason;
    }

    public Map<String, Object> nextStep() {
        return nextStep;
    }
}
