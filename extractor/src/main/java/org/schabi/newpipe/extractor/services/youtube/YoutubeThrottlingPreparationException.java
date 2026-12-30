package org.schabi.newpipe.extractor.services.youtube;

import org.schabi.newpipe.extractor.exceptions.ParsingException;

/** A local player preparation failure with a fixed, safe diagnostic stage. */
public final class YoutubeThrottlingPreparationException extends ParsingException {
    /** The operation that failed before a media request could be made. */
    public enum Stage {
        PLAYER_SOURCE, FUNCTION_EXTRACTION, FUNCTION_EXECUTION
    }

    private final Stage stage;

    public YoutubeThrottlingPreparationException(final Stage stage, final Throwable cause) {
        super("Player preparation failed at " + stage, cause);
        this.stage = stage;
    }

    public Stage getStage() {
        return stage;
    }
}
