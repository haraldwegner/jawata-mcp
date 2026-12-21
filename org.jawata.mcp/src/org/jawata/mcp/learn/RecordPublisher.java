package org.jawata.mcp.learn;

import java.nio.file.Path;

/**
 * The port through which the project record hands its saved file on to the plans repository (28i 1.3, part B2a): the record calls it once
 * after each meaningful change it has just saved, and the adapter that commits and pushes lives outside {@code learn}.
 */
public interface RecordPublisher {

    /** The state of a change that was not published. */
    String NOT_PUBLISHED = "not published";

    /** The state of a change that is committed and pushed. */
    String PUSHED = "pushed";

    /** The state of a change that is committed while the push was refused. */
    String PUSH_REFUSED = "committed, push refused";

    /**
     * Where a published change got to.
     *
     * @param state  one of {@link #NOT_PUBLISHED}, {@link #PUSHED} or {@link #PUSH_REFUSED}
     * @param reason the reason text, empty unless the push was refused
     * @param commit the id of the commit, empty when none was made
     */
    record PushState(String state, String reason, String commit) {
    }

    /**
     * Commits the saved record file and pushes the plans repository.
     *
     * @param recordFile the record file just saved
     * @param message    one line naming the change
     * @return where the change got to
     */
    PushState publish(Path recordFile, String message);

    /**
     * Pushes the already saved and committed record once more, and does nothing else.
     *
     * @param recordFile the record file whose repository is pushed
     * @return where the push got to
     */
    default PushState pushAgain(Path recordFile) {
        return new PushState(NOT_PUBLISHED, "this publisher cannot push again", "");
    }
}
