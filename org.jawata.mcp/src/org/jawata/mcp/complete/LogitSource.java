package org.jawata.mcp.complete;

/**
 * What the word completion needs from a next-token model: token ids of a text, the vocabulary, and the next-token
 * probabilities after a fed sequence.
 *
 * <p>{@link #feed} returns next-token PROBABILITIES over the vocabulary (a softmax, each value in [0,1], summing to 1),
 * not raw logits. This is inferred from the measured program, which compares the product of these values with the
 * threshold 1e-6 and takes their logarithm; the decoder task checks the convention against its model library.</p>
 */
public interface LogitSource {

    /**
     * The token ids of a text; empty when the text has no tokens.
     *
     * @param text the text to tokenise
     * @return the ids, in order, possibly empty
     */
    long[] encode(String text);

    /**
     * The token id an empty text is read as.
     *
     * @return the newline token id
     */
    long newlineId();

    /**
     * The vocabulary size; every array returned by {@link #feed} has this length.
     *
     * @return the number of tokens in the vocabulary
     */
    int vocabularySize();

    /**
     * The word, or piece of text, of a token id.
     *
     * @param id a token id in [0, vocabularySize)
     * @return the text of the token
     */
    String word(int id);

    /**
     * Feeds ids from position start on. Positions before start must already hold ids[0..start) from the previous feed.
     *
     * @param ids the whole id sequence of the context
     * @param start the first position that is not yet fed
     * @return the next-token probabilities after the last id fed, one per vocabulary token
     */
    float[] feed(long[] ids, int start);

    /**
     * The forward calls made so far.
     *
     * @return the count of forward calls since the source was created
     */
    long forwardCalls();
}
