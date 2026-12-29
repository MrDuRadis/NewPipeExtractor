package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider;
import org.schabi.newpipe.extractor.services.youtube.extractors.WebSabrSession.Status;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;
import org.schabi.newpipe.extractor.services.youtube.stream.SabrData;

import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WebSabrSessionTest {
    private static final String ENDPOINT = "https://r1.googlevideo.com/videoplayback?expire=42";

    private static JsonObject response() {
        return JsonObject.builder()
                .object("videoDetails").value("videoId", "video").end()
                .object("playabilityStatus").value("status", "OK").end()
                .object("streamingData")
                    .value("serverAbrStreamingUrl", ENDPOINT)
                    .array("adaptiveFormats").object().value("itag", 140).end().end()
                .end()
                .object("playerConfig").object("mediaCommonConfig")
                    .object("mediaUstreamerRequestConfig")
                        .value("videoPlaybackUstreamerConfig", "configuration")
                    .end().end().end()
                .done();
    }

    private Status status;

    private PoTokenResult resolve(final PoTokenProvider provider) {
        status = null;
        return WebSabrSession.resolve(provider, "video", result -> status = result);
    }

    @Test
    void keepsTokensFromOneProviderResult() {
        final var tokens = new PoTokenResult("visitor", "player", "stream");
        assertSame(tokens, resolve(id -> {
            assertEquals("video", id);
            return tokens;
        }));
    }

    @Test
    void missingOrBrokenProviderKeepsMetadataPath() {
        assertNull(resolve(null));
        assertEquals(Status.NO_PROVIDER, status);
        assertNull(resolve(id -> null));
        assertEquals(Status.PROVIDER_UNAVAILABLE, status);
        assertNull(resolve(id -> {
            throw new IllegalStateException();
        }));
        assertEquals(Status.PROVIDER_ERROR, status);
        assertNull(resolve(id -> new PoTokenResult("v", "p", null)));
        assertEquals(Status.INCOMPLETE_TOKENS, status);
        assertNull(resolve(id -> new PoTokenResult(" ", "p", "s")));
        assertNull(resolve(id -> new PoTokenResult("v", "", "s")));
        assertNull(resolve(id -> new PoTokenResult("v", "p", " ")));
    }

    @Test
    void propagatesCancellation() {
        assertThrows(CancellationException.class, () -> resolve(id -> {
            throw new CancellationException();
        }));
    }

    @Test
    void requiresPlayableMatchingVideo() {
        final var response = response();
        assertEquals(Status.AVAILABLE, WebSabrSession.classify(response, "video"));
        assertEquals(Status.WRONG_VIDEO, WebSabrSession.classify(response, "different"));
        response.getObject("playabilityStatus").put("status", "LOGIN_REQUIRED");
        assertEquals(Status.NOT_PLAYABLE, WebSabrSession.classify(response, "video"));
    }

    @Test
    void rejectsIncompleteStreams() {
        final var missingUrl = response();
        missingUrl.getObject("streamingData").remove("serverAbrStreamingUrl");
        assertEquals(Status.NO_ENDPOINT, WebSabrSession.classify(missingUrl, "video"));
        final var missingConfig = response();
        missingConfig.remove("playerConfig");
        assertEquals(Status.NO_CONFIG, WebSabrSession.classify(missingConfig, "video"));
        final var empty = response();
        empty.getObject("streamingData").getArray("adaptiveFormats").clear();
        assertEquals(Status.NO_FORMATS, WebSabrSession.classify(empty, "video"));
    }

    @Test
    void rejectsUntrustedEndpoints() {
        for (final String url : new String[]{"http://r1.googlevideo.com/", "broken url",
                "https://r1.googlevideo.com.invalid/", "https://user@r1.googlevideo.com/",
                "https://r1.googlevideo.com:8443/", "https://fakegooglevideo.com/"}) {
            final var response = response();
            response.getObject("streamingData").put("serverAbrStreamingUrl", url);
            assertEquals(Status.INVALID_ENDPOINT, WebSabrSession.classify(response, "video"));
        }
    }

    @Test
    void exposesConfigurationWithoutPrintingIt() {
        final var data = new SabrData("sensitive-config", 1, "version");
        assertEquals("sensitive-config", data.getUstreamerConfig());
        assertEquals(1, data.getClientId());
        assertEquals("version", data.getClientVersion());
        assertFalse(data.toString().contains("sensitive-config"));
    }
}
