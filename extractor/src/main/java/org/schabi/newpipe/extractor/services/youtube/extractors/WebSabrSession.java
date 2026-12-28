package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.CancellationException;

/** Validation for an optional WEB session. No shared token or visitor cache. */
final class WebSabrSession {
    private WebSabrSession() {
    }

    @Nullable
    static PoTokenResult resolve(@Nullable final PoTokenProvider provider,
                                 @Nonnull final String videoId) {
        if (provider == null) {
            return null;
        }
        try {
            final PoTokenResult tokens = provider.getWebClientPoToken(videoId);
            if (tokens == null || tokens.visitorData.isBlank()
                    || tokens.playerRequestPoToken.isBlank()
                    || tokens.streamingDataPoToken == null
                    || tokens.streamingDataPoToken.isBlank()) {
                return null;
            }
            return tokens;
        } catch (final CancellationException e) {
            throw e;
        } catch (final RuntimeException ignored) {
            // An unavailable WEB provider should leave the metadata-only path operational.
            return null;
        }
    }

    static boolean isUsable(@Nonnull final JsonObject response, @Nonnull final String videoId) {
        if (!videoId.equals(response.getObject("videoDetails").getString("videoId"))
                || !"OK".equals(response.getObject("playabilityStatus").getString("status"))) {
            return false;
        }
        final JsonObject data = response.getObject("streamingData");
        final String config = response.getObject("playerConfig").getObject("mediaCommonConfig")
                .getObject("mediaUstreamerRequestConfig").getString("videoPlaybackUstreamerConfig");
        final String url = data.getString("serverAbrStreamingUrl");
        if (config == null || config.isBlank() || url == null
                || data.getArray("adaptiveFormats").isEmpty()) {
            return false;
        }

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
