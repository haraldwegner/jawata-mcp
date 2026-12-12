package org.jawata.mcp.learn;

import java.util.regex.Pattern;

/**
 * The reading of an auditor's verdict. An auditor writes its verdict as a line that begins with {@code VERDICT: SIGN-OFF} or
 * {@code VERDICT: REFUSE}, or as a bold line that begins with {@code **Verdict: REFUSE.**} or {@code **Verdict: SIGN-OFF.**}; the last
 * readable verdict line of a text is its verdict. Only {@link Verdict#readFrom} turns text into a verdict.
 */
public record Audit(String id, Gate gate, String checkpoint, int round, Verdict verdict, String baselineSha, String auditedSha,
    java.time.Instant at, Source source) {

    /** The gate an audit stands at: the raw working document against the spec, the spec against the plan, or one checkpoint. */
    public enum Gate { RAW_SPEC, SPEC_PLAN, CHECKPOINT }

    /** Where an audit comes from: a spec-auditor hire that ended, or a file that was read in. */
    public sealed interface Source permits Hired, Imported {
    }

    /**
     * An audit written when a spec-auditor hire ended.
     *
     * @param hireId the id of the hire
     */
    public record Hired(String hireId) implements Source {
    }

    /**
     * An audit read from a file.
     *
     * @param file     the path of the file
     * @param fileSha  the SHA-256 of the file's bytes
     * @param signedAt when he signed the audit, or null until he does
     */
    public record Imported(String file, String fileSha, java.time.Instant signedAt) implements Source {
    }

    /**
     * Whether the audit counts: a verdict of NONE never counts; a hired audit counts; an imported audit counts once he has signed it.
     *
     * @return whether the audit counts
     */
    public boolean counts() {
        if (verdict == Verdict.NONE) {
            return false;
        }
        return switch (source) {
            case Hired hired -> true;
            case Imported imported -> imported.signedAt() != null;
        };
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
