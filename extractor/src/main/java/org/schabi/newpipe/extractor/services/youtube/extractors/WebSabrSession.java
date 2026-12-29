package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;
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
        REQUEST_FAILED, HTTP_ERROR, NOT_PLAYABLE, WRONG_VIDEO, NO_ENDPOINT, NO_CONFIG,
        NO_FORMATS, INVALID_ENDPOINT, EXPIRED, NO_AUDIO, FORMAT_ERROR, AVAILABLE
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
        if (!"OK".equals(response.getObject("playabilityStatus").getString("status"))) {
            return Status.NOT_PLAYABLE;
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
