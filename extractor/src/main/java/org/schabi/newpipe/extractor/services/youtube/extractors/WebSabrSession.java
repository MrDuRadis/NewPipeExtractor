package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;
import org.schabi.newpipe.extractor.services.youtube.YoutubeThrottlingPreparationException;
import org.schabi.newpipe.extractor.stream.StreamExtractor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/** Validation for an optional WEB session. No shared token or visitor cache. */
public final class WebSabrSession {
    /** Safe to expose in the player. Never include request data or server messages. */
    public enum Status implements StreamExtractor.StreamDiagnostics {
        NOT_REQUESTED, NO_PROVIDER, PROVIDER_UNAVAILABLE, PROVIDER_ERROR, INCOMPLETE_TOKENS,
        NO_PLAYER_CONTEXT, REQUEST_FAILED, HTTP_ERROR, MISSING_STATUS, UNKNOWN_STATUS,
        LOGIN_REQUIRED,
        LOGIN_REQUIRED_VERIFICATION, CONTENT_CHECK_REQUIRED, AGE_CHECK_REQUIRED,
        LIVE_STREAM_OFFLINE, UNPLAYABLE, UNPLAYABLE_CLIENT, UNPLAYABLE_REGION,
        UNPLAYABLE_TRY_LATER, PLAYER_ERROR, WRONG_VIDEO, NO_ENDPOINT, NO_CONFIG,
        NO_FORMATS, INVALID_ENDPOINT, EXPIRED, NO_AUDIO, FORMAT_ERROR, AVAILABLE,
        URL_PREPARED, URL_PREPARATION_FAILED
    }

    /** Local preparation outcome, independent of media HTTP responses. */
    public enum Preparation {
        NOT_RUN, NOT_NEEDED, PREPARED, PLAYER_ERROR, PLAYER_IO, PLAYER_SOURCE,
        PLAYER_FUNCTION_EXTRACTION, PLAYER_FUNCTION_EXECUTION, NO_RESULT, INVALID_RESULT,
        DESTINATION_CHANGED, QUERY_CHANGED, INVALID_INPUT, UNCHANGED;

        Status status() {
            return switch (this) {
                case PREPARED -> Status.URL_PREPARED;
                case NOT_NEEDED -> Status.AVAILABLE;
                default -> Status.URL_PREPARATION_FAILED;
            };
        }
    }

    /**
     * Per-extraction snapshot. A duration of -1 indicates a stage that did not run.
     *
     * @param status final optional WEB stream outcome
     * @param preparation result of the local media URL preparation stage
     * @param webMs duration of the WEB metadata path in milliseconds
     * @param prepareMs duration of the player manager call in milliseconds
     */
    public record Report(Status status, Preparation preparation, long webMs, long prepareMs)
            implements StreamExtractor.StreamDiagnostics {
    }

    static Preparation playerFailure(final Throwable error) {
        Throwable cause = error;
        Preparation outcome = Preparation.PLAYER_ERROR;
        for (int i = 0; i < 8 && cause != null; i++) {
            if (cause instanceof java.io.IOException) {
                return Preparation.PLAYER_IO;
            }
            if (cause instanceof YoutubeThrottlingPreparationException failure) {
                outcome = switch (failure.getStage()) {
                    case PLAYER_SOURCE -> Preparation.PLAYER_SOURCE;
                    case FUNCTION_EXTRACTION -> Preparation.PLAYER_FUNCTION_EXTRACTION;
                    case FUNCTION_EXECUTION -> Preparation.PLAYER_FUNCTION_EXECUTION;
                };
            }
            cause = cause.getCause();
        }
        return outcome;
    }

    private WebSabrSession() {
    }

    @Nullable
    static PoTokenResult resolve(@Nullable final PoTokenProvider provider,
                                 @Nonnull final String videoId,
                                 @Nonnull final Consumer<Status> report) {
        if (provider == null) {
            report.accept(Status.NO_PROVIDER);
            return null;
        }
        try {
            final PoTokenResult tokens = provider.getWebClientPoToken(videoId);
            if (tokens == null) {
                report.accept(Status.PROVIDER_UNAVAILABLE);
                return null;
            }
            if (tokens.visitorData.isBlank()
                    || tokens.playerRequestPoToken.isBlank()
                    || tokens.streamingDataPoToken == null
                    || tokens.streamingDataPoToken.isBlank()) {
                report.accept(Status.INCOMPLETE_TOKENS);
                return null;
            }
            return tokens;
        } catch (final CancellationException e) {
            throw e;
        } catch (final RuntimeException ignored) {
            report.accept(Status.PROVIDER_ERROR);
            return null;
        }
    }

    @Nonnull
    static Status classify(@Nonnull final JsonObject response, @Nonnull final String videoId) {
        final JsonObject playability = response.getObject("playabilityStatus");
        final String status = playability.getString("status", "");
        if (!"OK".equals(status)) {
            return rejection(status, playability.getString("reason", ""));
        }
        if (!videoId.equals(response.getObject("videoDetails").getString("videoId"))) {
            return Status.WRONG_VIDEO;
        }
        final JsonObject data = response.getObject("streamingData");
        final String config = response.getObject("playerConfig").getObject("mediaCommonConfig")
                .getObject("mediaUstreamerRequestConfig").getString("videoPlaybackUstreamerConfig");
        final String url = data.getString("serverAbrStreamingUrl");
        if (url == null || url.isBlank()) {
            return Status.NO_ENDPOINT;
        }
        if (config == null || config.isBlank()) {
            return Status.NO_CONFIG;
        }
        if (data.getArray("adaptiveFormats").isEmpty()) {
            return Status.NO_FORMATS;
        }
        return trustedEndpoint(url) ? Status.AVAILABLE : Status.INVALID_ENDPOINT;
    }

    // Only fixed categories leave this method. Localized or new reasons retain the
    // structured status. Never return the raw reason, status or server messages.
    private static Status rejection(final String status, final String reason) {
        if (status.isBlank()) {
            return Status.MISSING_STATUS;
        }
        return switch (status) {
            case "LOGIN_REQUIRED" -> reason.contains("confirm you’re not a bot")
                    || reason.contains("confirm you're not a bot")
                    ? Status.LOGIN_REQUIRED_VERIFICATION : Status.LOGIN_REQUIRED;
            case "CONTENT_CHECK_REQUIRED" -> Status.CONTENT_CHECK_REQUIRED;
            case "AGE_CHECK_REQUIRED" -> Status.AGE_CHECK_REQUIRED;
            case "LIVE_STREAM_OFFLINE" -> Status.LIVE_STREAM_OFFLINE;
            case "UNPLAYABLE" -> unplayable(reason);
            case "ERROR" -> Status.PLAYER_ERROR;
            default -> Status.UNKNOWN_STATUS;
        };
    }

    private static Status unplayable(final String reason) {
        if (reason.contains("not available on this app")
                || reason.contains("not available on this client")) {
            return Status.UNPLAYABLE_CLIENT;
        }
        if (reason.contains("not available in your country")) {
            return Status.UNPLAYABLE_REGION;
        }
        if (reason.toLowerCase(Locale.ROOT).contains("try again later")) {
            return Status.UNPLAYABLE_TRY_LATER;
        }
        return Status.UNPLAYABLE;
    }

    // Check the existing player manager's result without rebuilding a signed query.
    // The host, path and every unrelated query field must stay byte-for-byte identical.
    static Preparation checkPreparedUrl(final String original, @Nullable final String prepared) {
        if (prepared == null || prepared.isEmpty()) {
            return Preparation.NO_RESULT;
        }
        if (!trustedEndpoint(prepared)) {
            return Preparation.INVALID_RESULT;
        }
        final int query = original.indexOf('?');
        if (query < 0) {
            return original.equals(prepared)
                    ? Preparation.NOT_NEEDED : Preparation.DESTINATION_CHANGED;
        }
        if (!prepared.startsWith(original.substring(0, query + 1))) {
            return Preparation.DESTINATION_CHANGED;
        }
        final String[] before = original.substring(query + 1).split("&", -1);
        final String[] after = prepared.substring(query + 1).split("&", -1);
        if (before.length != after.length) {
            return Preparation.QUERY_CHANGED;
        }
        boolean changed = false;
        for (int i = 0; i < before.length; i++) {
            if (before[i].equals("n") || before[i].startsWith("n=")) {
                if (changed || before[i].length() <= 2) {
                    return Preparation.INVALID_INPUT;
                }
                if (!after[i].startsWith("n=") || after[i].length() <= 2) {
                    return Preparation.INVALID_RESULT;
                }
                if (before[i].equals(after[i])) {
                    return Preparation.UNCHANGED;
                }
                changed = true;
            } else if (!before[i].equals(after[i])) {
                return Preparation.QUERY_CHANGED;
            }
        }
        return changed ? Preparation.PREPARED : Preparation.NOT_NEEDED;
    }

    private static boolean trustedEndpoint(final String url) {
        // The client may send a session token to this endpoint.
        try {
            final URI endpoint = URI.create(url);
            final String host = endpoint.getHost();
            return "https".equalsIgnoreCase(endpoint.getScheme())
                    && endpoint.getRawUserInfo() == null && endpoint.getRawFragment() == null
                    && (endpoint.getPort() == -1 || endpoint.getPort() == 443)
                    && host != null && host.toLowerCase(Locale.ROOT).endsWith(".googlevideo.com");
        } catch (final IllegalArgumentException ignored) {
            return false;
        }
    }
}
