package org.jawata.mcp.learn;

import java.util.regex.Pattern;

/**
 * The reading of an auditor's verdict. An auditor writes its verdict as a line that begins with {@code VERDICT: SIGN-OFF} or
 * {@code VERDICT: REFUSE}, or as a bold line that begins with {@code **Verdict: REFUSE.**} or {@code **Verdict: SIGN-OFF.**}; the last
 * readable verdict line of a text is its verdict. Only {@link Verdict#readFrom} turns text into a verdict.
 */
public final class Audit {

    private Audit() {
    }

    /**
     * The verdict an auditor gave: {@code SIGN_OFF}, {@code REFUSE}, or {@code NONE} when the text holds no readable verdict line.
     */
    public enum Verdict {
        SIGN_OFF, REFUSE, NONE;

        /** A verdict line: the plain form {@code VERDICT:} or the bold form {@code **Verdict:}, then the verdict word as a whole word. */
        private static final Pattern VERDICT_LINE = Pattern.compile("^\\s*(?:VERDICT:|\\*\\*Verdict:)\\s*(SIGN-OFF|REFUSE)\\b");

        /**
         * Reads the verdict of an auditor's text: the last line that begins with a readable verdict, in either form, wins; a text with no
         * such line, a null text or a blank text gives {@code NONE}.
         *
         * @param text the auditor's text, may be null
         * @return the verdict the text gives, never null
         */
        public static Verdict readFrom(String text) {
            if (text == null) {
                return NONE;
            }
            Verdict verdict = NONE;
            for (String line : text.split("\\R")) {
                var matcher = VERDICT_LINE.matcher(line);
                if (matcher.find()) {
                    verdict = "SIGN-OFF".equals(matcher.group(1)) ? SIGN_OFF : REFUSE;
                }
            }
            return verdict;
        }
    }
}
