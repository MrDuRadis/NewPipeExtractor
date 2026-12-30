package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;
import com.grack.nanojson.JsonWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.services.youtube.extractors.WebSabrSession.Status;
import org.schabi.newpipe.extractor.services.youtube.stream.YoutubeSabrStream;
import org.schabi.newpipe.extractor.stream.deliverysource.uri.HttpDeliverySource;
import org.schabi.newpipe.extractor.stream.interfaces.Stream;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.schabi.newpipe.extractor.ServiceList.YouTube;

/** Full fetchPage to getStreams path with synthetic responses and no network access. */
class WebSabrExtractionTest {
    private static final String VIDEO = "testVideo01";
    private static final String OTHER = "testVideo02";
    private static final String PRIMARY = "https://r1.googlevideo.com/videoplayback?itag=140";
    private static final String SABR = "https://r2.googlevideo.com/videoplayback?expire=4102444800";
    private static final String VERSION = "2.20261201.00.00";
    private final Downloader previous = NewPipe.getDownloader();
    private final List<String> webRequests = new CopyOnWriteArrayList<>();
    private final JsonObject web = response(true);
    private final JsonObject primary = response(false);
    private int webStatus = 200;
    private String script = "signatureTimestamp:21002";
    private final List<String> scriptRequests = new CopyOnWriteArrayList<>();

    private static JsonObject response(final boolean isWeb) {
        final var result = JsonObject.builder()
                .object("videoDetails").value("videoId", VIDEO).end()
                .object("playabilityStatus").value("status", "OK").end()
                .object("streamingData").array("adaptiveFormats")
                    .object().value("itag", 140).value("mimeType", "audio/mp4")
                        .value("url", isWeb ? "https://unused.invalid/audio" : PRIMARY).end()
                .end().end()
                .done();
        if (isWeb) {
            final var data = result.getObject("streamingData");
            data.put("serverAbrStreamingUrl", SABR);
            data.put("hlsManifestUrl", "https://unused.invalid/manifest");
            data.getArray("adaptiveFormats").add(JsonObject.builder()
                    .value("itag", 137).value("mimeType", "video/mp4")
                    .value("width", 1920).value("height", 1080).done());
            result.put("playerConfig", JsonObject.builder().object("mediaCommonConfig")
                    .object("mediaUstreamerRequestConfig")
                    .value("videoPlaybackUstreamerConfig", "web-config").end().end().done());
        }
        return result;
    }

    @BeforeEach
    void init() {
        YoutubeJavaScriptPlayerManager.clearAllCaches();
        YoutubeParsingHelper.resetClientVersion();
        YoutubeStreamExtractor.setPoTokenProvider(id ->
                new PoTokenResult("web-visitor", "request-" + id, "media-" + id));
        NewPipe.init(new Downloader() {
            @Override
            public Response execute(final Request request) {
                final String url = request.url();
                assertFalse(url.contains("request-" + VIDEO));
                assertFalse(url.contains("media-" + VIDEO));
                if (url.endsWith("/iframe_api")) {
                    return reply(url, 200, "player\\/1234abcd\\/");
                }
                if (url.endsWith("/base.js")) {
                    scriptRequests.add(url);
                    return reply(url, 200, script);
                }
                if (url.endsWith("/sw.js_data")) {
                    // The WEB client version is read at [0][2][0][0][16].
                    return reply(url, 200, "[[0,0,[[[" + "0,".repeat(16)
                            + "\"" + VERSION + "\"]]]]]");
                }
                if (url.contains("/visitor_id?") || url.contains("/next?")) {
                    return reply(url, 200,
                            "{\"responseContext\":{\"visitorData\":\"synthetic-visitor-data\"}}");
                }
                if (url.contains("/player?")) {
                    final String body = new String(request.dataToSend(), StandardCharsets.UTF_8);
                    final String id;
                    try {
                        id = JsonParser.object().from(body).getString("videoId");
                    } catch (final JsonParserException e) {
                        throw new AssertionError(e);
                    }
                    assertTrue(VIDEO.equals(id) || OTHER.equals(id));
                    assertFalse(body.contains("media-" + VIDEO));
                    assertFalse(body.contains("media-" + OTHER));
                    if (url.startsWith(YoutubeParsingHelper.YOUTUBEI_V1_GAPIS_URL)) {
                        assertFalse(body.contains("web-visitor"));
                        assertFalse(body.contains("serviceIntegrityDimensions"));
                        return reply(url, 200,
                                JsonWriter.string(primary).replace(VIDEO, id));
                    }
                    webRequests.add(body);
                    final String json = JsonWriter.string(web);
                    return reply(url, webStatus, OTHER.equals(id)
                            ? json.replace(VIDEO, OTHER).replace("web-config", "second-config")
                            : json);
                }
                throw new AssertionError("Unexpected extractor request");
            }
        }, NewPipe.getPreferredLocalization(), NewPipe.getPreferredContentCountry());
    }

    private static Response reply(final String url, final int status, final String body) {
        return new Response(status, "fixture", Map.of(), body, url);
    }

    @AfterEach
    void cleanup() {
        YoutubeJavaScriptPlayerManager.clearAllCaches();
        YoutubeStreamExtractor.setPoTokenProvider(null);
        YoutubeParsingHelper.resetClientVersion();
        NewPipe.init(previous, NewPipe.getPreferredLocalization(),
                NewPipe.getPreferredContentCountry());
    }

    private List<Stream> extract() throws Exception {
        return extract(VIDEO, Status.AVAILABLE);
    }

    private List<Stream> extract(final String id, final Status expected) throws Exception {
        final var extractor = YouTube.getStreamExtractor("https://www.youtube.com/watch?v=" + id);
        extractor.fetchPage();
        final var streams = extractor.getStreams();
        final var report = assertInstanceOf(WebSabrSession.Report.class,
                extractor.getStreamDiagnostics());
        assertEquals(expected, report.status());
        assertTrue(report.webMs() >= 0);
        if (expected == Status.URL_PREPARATION_FAILED) {
            assertEquals(WebSabrSession.Preparation.PLAYER_FUNCTION_EXTRACTION,
                    report.preparation());
            assertTrue(report.prepareMs() >= 0);
            assertFalse(report.toString().contains("fixture"));
            assertFalse(report.toString().contains(VIDEO));
        } else if (expected == Status.AVAILABLE) {
            assertEquals(WebSabrSession.Preparation.NOT_NEEDED, report.preparation());
            assertTrue(report.prepareMs() >= 0);
        } else if (expected == Status.UNPLAYABLE || expected == Status.NO_PROVIDER) {
            assertEquals(WebSabrSession.Preparation.NOT_RUN, report.preparation());
            assertEquals(-1L, report.prepareMs());
        }
        final var first = assertInstanceOf(HttpDeliverySource.class,
                streams.get(0).getDeliverySource());
        assertEquals(HttpDeliverySource.HttpMethod.GET, first.getHttpMethod());
        assertTrue(first.getUri().getUri().startsWith(PRIMARY + "&cpn="));
        assertFalse(first.getUri().getUri().contains("pot="));
        return streams;
    }

    @Test
    void keepsWebCredentialsAndTracksTogether() throws Exception {
        final var streams = extract();
        assertEquals(2, streams.size());
        assertEquals(1, webRequests.size());
        final var body = JsonParser.object().from(webRequests.get(0));
        final var playback = body.getObject("playbackContext").getObject("contentPlaybackContext");
        assertEquals(21002, playback.getInt("signatureTimestamp"));
        assertEquals("https://www.youtube.com/watch?v=" + VIDEO, playback.getString("referer"));
        assertEquals("web-visitor", body.getObject("context").getObject("client")
                .getString("visitorData"));
        assertEquals("request-" + VIDEO, body.getObject("serviceIntegrityDimensions")
                .getString("poToken"));
        final var stream = assertInstanceOf(YoutubeSabrStream.class, streams.get(1));
        assertEquals("media-" + VIDEO, stream.getPoToken());
        assertEquals("web-config", stream.getSabrData().getUstreamerConfig());
        assertEquals(VERSION, stream.getSabrData().getClientVersion());
        assertEquals(1, stream.getDemuxedAudioStreams().size());
        assertEquals(1, stream.getDemuxedVideoStreams().size());
        final var http = assertInstanceOf(HttpDeliverySource.class, stream.getDeliverySource());
        assertEquals(HttpDeliverySource.HttpMethod.POST, http.getHttpMethod());
        assertEquals(SABR, http.getUri().getUri());
        assertEquals(4102444800L, http.getUri().getExpirationTimestamp());
    }

    @Test
    void missingPlayerVersionUsesOnlyMetadataAndKeepsDirectPlayback() throws Exception {
        script = "no player version";
        assertEquals(1, extract(VIDEO, Status.NO_PLAYER_CONTEXT).size());
        assertEquals(1, webRequests.size());
        assertFalse(webRequests.get(0).contains("playbackContext"));
        assertFalse(webRequests.get(0).contains("serviceIntegrityDimensions"));
    }

    @Test
    void disabledProviderDoesNotRequestPlayerVersionForWeb() throws Exception {
        YoutubeStreamExtractor.setPoTokenProvider(null);
        assertEquals(1, extract(VIDEO, Status.NO_PROVIDER).size());
        assertTrue(scriptRequests.isEmpty());
        assertEquals(1, webRequests.size());
        assertFalse(webRequests.get(0).contains("playbackContext"));
    }

    @Test
    void successfulHttpWithDeniedPlaybackKeepsDirectStreamsAndDoesNotRetry() throws Exception {
        web.getObject("playabilityStatus").put("status", "UNPLAYABLE");
        assertEquals(1, extract(VIDEO, Status.UNPLAYABLE).size());
        assertEquals(1, webRequests.size());
        assertTrue(webRequests.get(0).contains("serviceIntegrityDimensions"));
    }

    @Test
    void missingPlayabilityIsNotReportedAsAnExplicitDenial() throws Exception {
        web.remove("playabilityStatus");
        assertEquals(1, extract(VIDEO, Status.MISSING_STATUS).size());
        assertEquals(1, webRequests.size());
    }

    @Test
    void rejectsHttpErrorEvenWithPlausibleJson() throws Exception {
        webStatus = 403;
        assertEquals(1, extract(VIDEO, Status.HTTP_ERROR).size());
        assertEquals(1, webRequests.size());
    }

    @Test
    void missingPlayerUrlSupportKeepsDirectStreamsAndSkipsTheRawEndpoint() throws Exception {
        // The fixture player supplies a timestamp only.
        web.getObject("streamingData").put("serverAbrStreamingUrl", SABR + "&n=fixture");
        assertEquals(1, extract(VIDEO, Status.URL_PREPARATION_FAILED).size());
        assertEquals(1, webRequests.size());
    }

    @Test
    void discardsExpiredEndpoint() throws Exception {
        web.getObject("streamingData").put("serverAbrStreamingUrl",
                SABR.replace("4102444800", "1"));
        assertEquals(1, extract(VIDEO, Status.EXPIRED).size());
    }

    @Test
    void ignoresOneMalformedFormatWithoutDiscardingTheOthers() throws Exception {
        web.getObject("streamingData").getArray("adaptiveFormats")
                .add(JsonObject.builder().value("itag", 140).done());
        final var stream = assertInstanceOf(YoutubeSabrStream.class, extract().get(1));
        assertEquals(1, stream.getDemuxedAudioStreams().size());
        assertEquals(1, stream.getDemuxedVideoStreams().size());
    }

    @Test
    void rejectsDifferentVideo() throws Exception {
        web.getObject("videoDetails").put("videoId", "otherVideo1");
        assertEquals(1, extract(VIDEO, Status.WRONG_VIDEO).size());
    }

    @Test
    void noSessionWhenOnlyAudioIsProtected() throws Exception {
        web.getObject("streamingData").getArray("adaptiveFormats").getObject(0)
                .put("drmFamilies", List.of("test"));
        assertEquals(1, extract(VIDEO, Status.NO_AUDIO).size());
    }

    @Test
    void providerReplacementTakesEffectOnNextVideoFetch() throws Exception {
        YoutubeStreamExtractor.setPoTokenProvider(id -> {
            YoutubeStreamExtractor.setPoTokenProvider(null);
            return new PoTokenResult("visitor", "player", "stream");
        });
        assertEquals(2, extract().size());
        assertEquals(1, extract(VIDEO, Status.NO_PROVIDER).size());
        assertEquals(2, webRequests.size());
        assertFalse(webRequests.get(1).contains("serviceIntegrityDimensions"));
    }

    @Test
    void concurrentVideosKeepTheirOwnVisitorTokensAndConfig() throws Exception {
        // Keep the global version lookup outside the concurrent part of this test.
        assertEquals(VERSION, YoutubeParsingHelper.getClientVersion());
        final var ready = new CountDownLatch(2);
        YoutubeStreamExtractor.setPoTokenProvider(id -> {
            ready.countDown();
            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS), "Both fetches must overlap");
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            return new PoTokenResult("visitor-" + id, "request-" + id, "media-" + id);
        });

        final var pool = Executors.newFixedThreadPool(2);
        try {
            final var first = pool.submit(() -> extract(VIDEO, Status.AVAILABLE));
            final var second = pool.submit(() -> extract(OTHER, Status.AVAILABLE));
            final var a = assertInstanceOf(YoutubeSabrStream.class,
                    first.get(10, TimeUnit.SECONDS).get(1));
            final var b = assertInstanceOf(YoutubeSabrStream.class,
                    second.get(10, TimeUnit.SECONDS).get(1));
            assertEquals("media-" + VIDEO, a.getPoToken());
            assertEquals("media-" + OTHER, b.getPoToken());
            assertEquals("web-config", a.getSabrData().getUstreamerConfig());
            assertEquals("second-config", b.getSabrData().getUstreamerConfig());
            assertEquals(2, webRequests.size());
            for (final String request : webRequests) {
                final var body = JsonParser.object().from(request);
                final String id = body.getString("videoId");
                final var playback = body.getObject("playbackContext")
                        .getObject("contentPlaybackContext");
                assertEquals("https://www.youtube.com/watch?v=" + id,
                        playback.getString("referer"));
                assertEquals("visitor-" + id, body.getObject("context").getObject("client")
                        .getString("visitorData"));
                assertEquals("request-" + id, body.getObject("serviceIntegrityDimensions")
                        .getString("poToken"));
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void cancelledProviderStopsExtraction() {
        YoutubeStreamExtractor.setPoTokenProvider(id -> {
            throw new CancellationException();
        });
        assertThrows(CancellationException.class, this::extract);
        assertTrue(webRequests.isEmpty());
    }
}
