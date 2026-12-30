package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.services.youtube.PoTokenProvider;
import org.schabi.newpipe.extractor.services.youtube.extractors.WebSabrSession.Preparation;
import org.schabi.newpipe.extractor.services.youtube.extractors.WebSabrSession.Status;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;
import org.schabi.newpipe.extractor.services.youtube.YoutubeThrottlingPreparationException;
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

    @Test
    void validatesOnlyTheExpectedPlayerUrlChange() {
        final String original = ENDPOINT + "&n=sample&extra=a%2Bb";
        final String prepared = ENDPOINT + "&n=result&extra=a%2Bb";
        assertEquals(Preparation.NOT_NEEDED, WebSabrSession.checkPreparedUrl(ENDPOINT, ENDPOINT));
        assertEquals(Preparation.PREPARED, WebSabrSession.checkPreparedUrl(original, prepared));
        assertEquals(Preparation.PREPARED, WebSabrSession.checkPreparedUrl(
                ENDPOINT.replace("expire=42", "n=sample"),
                ENDPOINT.replace("expire=42", "n=result")));
        assertEquals(Preparation.NO_RESULT, WebSabrSession.checkPreparedUrl(original, null));
        assertEquals(Preparation.UNCHANGED, WebSabrSession.checkPreparedUrl(original, original));
        assertEquals(Preparation.DESTINATION_CHANGED, WebSabrSession.checkPreparedUrl(
                original, prepared.replace("r1.", "r2.")));
        assertEquals(Preparation.INVALID_RESULT, WebSabrSession.checkPreparedUrl(
                original, prepared.replace("result", "")));
        for (final String invalid : new String[]{ENDPOINT, prepared.replace("a%2Bb", "a+b"),
                prepared + "&new=1"}) {
            assertEquals(Preparation.QUERY_CHANGED,
                    WebSabrSession.checkPreparedUrl(original, invalid));
        }
        assertEquals(Preparation.INVALID_INPUT, WebSabrSession.checkPreparedUrl(
                original + "&n=other", prepared + "&n=other"));
    }

    @Test
    void reportsOnlyFixedCategoriesForPlayerFailures() {
        final var io = new java.io.IOException("private URL");
        assertEquals(Preparation.PLAYER_IO, WebSabrSession.playerFailure(new Exception(io)));
        assertEquals(Preparation.PLAYER_ERROR,
                WebSabrSession.playerFailure(new Exception("token")));
        for (final Preparation outcome : Preparation.values()) {
            if (outcome != Preparation.PREPARED && outcome != Preparation.NOT_NEEDED) {
                assertEquals(Status.URL_PREPARATION_FAILED, outcome.status());
            }
        }
    }

    @Test
    void reportsSpecificPlayerPreparationStagesWithoutRawExceptionText() {
        final var hidden = new IllegalStateException("private URL");
        final var stages = YoutubeThrottlingPreparationException.Stage.values();
        final var expected = new Preparation[]{Preparation.PLAYER_SOURCE,
                Preparation.PLAYER_FUNCTION_EXTRACTION, Preparation.PLAYER_FUNCTION_EXECUTION};
        for (int i = 0; i < stages.length; i++) {
            assertEquals(expected[i], WebSabrSession.playerFailure(
                    new Exception(new YoutubeThrottlingPreparationException(stages[i], hidden))));
        }
        assertEquals(Preparation.PLAYER_IO, WebSabrSession.playerFailure(
                new YoutubeThrottlingPreparationException(stages[0],
                        new java.io.IOException("private URL"))));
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
        assertEquals(Status.LOGIN_REQUIRED, WebSabrSession.classify(response, "video"));
    }

    @Test
    void separatesMissingUnknownAndKnownStatusesWithoutEchoingText() {
        final var response = response();
        final var playback = response.getObject("playabilityStatus");
        playback.remove("status");
        assertEquals(Status.MISSING_STATUS, WebSabrSession.classify(response, "video"));
        playback.put("status", "private-formatted-status");
        playback.put("reason", "https://private.invalid/?token=secret");
        assertEquals(Status.UNKNOWN_STATUS, WebSabrSession.classify(response, "video"));
        playback.put("status", "ERROR");
        assertEquals(Status.PLAYER_ERROR, WebSabrSession.classify(response, "video"));
        playback.put("status", "UNPLAYABLE");
        assertEquals(Status.UNPLAYABLE, WebSabrSession.classify(response, "video"));
        playback.put("reason", "This video is not available on this app.");
        assertEquals(Status.UNPLAYABLE_CLIENT, WebSabrSession.classify(response, "video"));
        playback.put("reason", "This video is not available in your country.");
        assertEquals(Status.UNPLAYABLE_REGION, WebSabrSession.classify(response, "video"));
        playback.put("reason", "Please try again later.");
        assertEquals(Status.UNPLAYABLE_TRY_LATER, WebSabrSession.classify(response, "video"));
        playback.put("status", "LOGIN_REQUIRED");
        playback.put("reason", "Sign in to confirm you’re not a bot");
        assertEquals(Status.LOGIN_REQUIRED_VERIFICATION,
                WebSabrSession.classify(response, "video"));
        for (final Status known : new Status[]{Status.AGE_CHECK_REQUIRED,
                Status.CONTENT_CHECK_REQUIRED, Status.LIVE_STREAM_OFFLINE}) {
            playback.put("status", known.name());
            assertEquals(known, WebSabrSession.classify(response, "video"));
        }
        response.remove("playabilityStatus");
        assertEquals(Status.MISSING_STATUS, WebSabrSession.classify(response, "video"));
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
