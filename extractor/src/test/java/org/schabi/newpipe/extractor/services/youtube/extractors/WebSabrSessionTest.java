package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;
import org.schabi.newpipe.extractor.services.youtube.stream.SabrData;

import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void keepsTokensFromOneProviderResult() {
        final var tokens = new PoTokenResult("visitor", "player", "stream");
        assertSame(tokens, WebSabrSession.resolve(id -> {
            assertEquals("video", id);
            return tokens;
        }, "video"));
    }

    @Test
    void missingOrBrokenProviderKeepsMetadataPath() {
        assertNull(WebSabrSession.resolve(null, "video"));
        assertNull(WebSabrSession.resolve(id -> null, "video"));
        assertNull(WebSabrSession.resolve(id -> {
            throw new IllegalStateException();
        }, "video"));
        assertNull(WebSabrSession.resolve(id -> new PoTokenResult("v", "p", null), "video"));
        assertNull(WebSabrSession.resolve(id -> new PoTokenResult(" ", "p", "s"), "video"));
        assertNull(WebSabrSession.resolve(id -> new PoTokenResult("v", "", "s"), "video"));
        assertNull(WebSabrSession.resolve(id -> new PoTokenResult("v", "p", " "), "video"));
    }

    @Test
    void propagatesCancellation() {
        assertThrows(CancellationException.class, () -> WebSabrSession.resolve(id -> {
            throw new CancellationException();
        }, "video"));
    }

    @Test
    void requiresPlayableMatchingVideo() {
        final var response = response();
        assertTrue(WebSabrSession.isUsable(response, "video"));
        assertFalse(WebSabrSession.isUsable(response, "different"));
        response.getObject("playabilityStatus").put("status", "LOGIN_REQUIRED");
        assertFalse(WebSabrSession.isUsable(response, "video"));
    }

    @Test
    void rejectsIncompleteStreams() {
        final var missingConfig = response();
        missingConfig.remove("playerConfig");
        assertFalse(WebSabrSession.isUsable(missingConfig, "video"));
        final var empty = response();
        empty.getObject("streamingData").getArray("adaptiveFormats").clear();
        assertFalse(WebSabrSession.isUsable(empty, "video"));
    }

    @Test
    void rejectsUntrustedEndpoints() {
        for (final String url : new String[]{"http://r1.googlevideo.com/", "broken url",
                "https://r1.googlevideo.com.invalid/", "https://user@r1.googlevideo.com/",
                "https://r1.googlevideo.com:8443/", "https://fakegooglevideo.com/"}) {
            final var response = response();
            response.getObject("streamingData").put("serverAbrStreamingUrl", url);
            assertFalse(WebSabrSession.isUsable(response, "video"));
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
