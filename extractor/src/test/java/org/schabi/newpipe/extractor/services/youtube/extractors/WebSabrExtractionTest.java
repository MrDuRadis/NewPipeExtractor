package org.schabi.newpipe.extractor.services.youtube.extractors;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.services.youtube.PoTokenResult;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.services.youtube.stream.YoutubeSabrStream;
import org.schabi.newpipe.extractor.stream.deliverysource.uri.HttpDeliverySource;
import org.schabi.newpipe.extractor.stream.interfaces.Stream;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.schabi.newpipe.extractor.ServiceList.YouTube;

/** Full fetchPage to getStreams path with synthetic responses and no network access. */
class WebSabrExtractionTest {
    private static final String VIDEO = "testVideo01";
    private static final String PRIMARY = "https://r1.googlevideo.com/videoplayback?itag=140";
    private static final String SABR = "https://r2.googlevideo.com/videoplayback?expire=4102444800";
    private static final String VERSION = "2.20261201.00.00";
    private final Downloader previous = NewPipe.getDownloader();
    private final List<String> webRequests = new ArrayList<>();
    private final JsonObject web = response(true);
    private final JsonObject primary = response(false);
    private int webStatus = 200;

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
        YoutubeParsingHelper.resetClientVersion();
        YoutubeStreamExtractor.setPoTokenProvider(id ->
                new PoTokenResult("web-visitor", "request-" + id, "media-" + id));
        NewPipe.init(new Downloader() {
            @Override
            public Response execute(final Request request) {
                final String url = request.url();
                assertFalse(url.contains("request-" + VIDEO));
                assertFalse(url.contains("media-" + VIDEO));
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
                    assertFalse(body.contains("media-" + VIDEO));
                    if (url.startsWith(YoutubeParsingHelper.YOUTUBEI_V1_GAPIS_URL)) {
                        assertFalse(body.contains("web-visitor"));
                        assertFalse(body.contains("serviceIntegrityDimensions"));
                        return reply(url, 200, JsonWriter.string(primary));
                    }
                    webRequests.add(body);
                    return reply(url, webStatus, JsonWriter.string(web));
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
        YoutubeStreamExtractor.setPoTokenProvider(null);
        YoutubeParsingHelper.resetClientVersion();
        NewPipe.init(previous, NewPipe.getPreferredLocalization(),
                NewPipe.getPreferredContentCountry());
    }

    private List<Stream> extract() throws Exception {
        final var extractor = YouTube.getStreamExtractor(
                "https://www.youtube.com/watch?v=" + VIDEO);
        extractor.fetchPage();
        final var streams = extractor.getStreams();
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
    void rejectsHttpErrorEvenWithPlausibleJson() throws Exception {
        webStatus = 403;
        assertEquals(1, extract().size());
        assertEquals(1, webRequests.size());
    }

    @Test
    void discardsExpiredEndpoint() throws Exception {
        web.getObject("streamingData").put("serverAbrStreamingUrl",
                SABR.replace("4102444800", "1"));
        assertEquals(1, extract().size());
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
        assertEquals(1, extract().size());
    }

    @Test
    void noSessionWhenOnlyAudioIsProtected() throws Exception {
        web.getObject("streamingData").getArray("adaptiveFormats").getObject(0)
                .put("drmFamilies", List.of("test"));
        assertEquals(1, extract().size());
    }

    @Test
    void providerReplacementTakesEffectOnNextVideoFetch() throws Exception {
        YoutubeStreamExtractor.setPoTokenProvider(id -> {
            YoutubeStreamExtractor.setPoTokenProvider(null);
            return new PoTokenResult("visitor", "player", "stream");
        });
        assertEquals(2, extract().size());
        assertEquals(1, extract().size());
        assertEquals(2, webRequests.size());
        assertFalse(webRequests.get(1).contains("serviceIntegrityDimensions"));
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
