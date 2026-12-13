package org.jawata.mcp.execution;

import java.util.Optional;

/**
 * What a person or a lead decided about the result of a hire (28h-bugfixes FX-E1d): the one value the engine keeps for it, in
 * {@link HireRegistry#judge} and {@link HireRegistry#judgementOf}. The person's accept or reject and the lead's "accepted with a fix"
 * used to live in two places on the agent side; now the card, the answer and the report all read this one record.
 *
 * @param by     who judged: the person at the chat, or the lead that hired it
 * @param word   what was decided: one of {@link #ACCEPTED}, {@link #REJECTED}, {@link #ACCEPTED_WITH_FIX}
 * @param why    the reason given, when one was
 * @param commit the commit that kept the work, when there is one
 */
public record Judgement(By by, String word, Optional<String> why, Optional<String> commit) {

    /** Who made the judgement. */
    public enum By {
        /** The person at the chat, who answered the proposal of a hire's result. */
        PERSON,
        /** The lead that hired it, by issuing a further hire that fixes the result. */
        LEAD
    }

    /** The result was taken as it is. */
    public static final String ACCEPTED = "accepted";

    /** The result was turned down. */
    public static final String REJECTED = "rejected";

    /** The result was taken once a further hire fixed it. */
    public static final String ACCEPTED_WITH_FIX = "accepted-with-fix";

    /**
     * This judgement as the object a hire's answer carries under the key {@code judgement}: {@code by} (the name of {@link By}) and
     * {@code word}, and {@code why} and {@code commit} only when there is one. It is never the key {@code verdict}, which is the audit's sign-off.
     *
     * @return a new map in the order by, word, why, commit
     */
    public java.util.Map<String, Object> asAnswer() {
        java.util.Map<String, Object> answer = new java.util.LinkedHashMap<>();
        answer.put("by", by.name());
        answer.put("word", word);
        why.ifPresent(reason -> answer.put("why", reason));
        commit.ifPresent(sha -> answer.put("commit", sha));
        return answer;
    }
}
