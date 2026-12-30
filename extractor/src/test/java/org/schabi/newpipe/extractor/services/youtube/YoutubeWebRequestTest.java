package org.schabi.newpipe.extractor.services.youtube;

import com.grack.nanojson.JsonWriter;
import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.services.youtube.stream.SabrData;
import org.schabi.newpipe.extractor.services.youtube.stream.YoutubeSabrStream;
import org.schabi.newpipe.extractor.stream.deliverysource.DeliverySource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

class YoutubeWebRequestTest {
    @Test
    void separatesRequestCredentialsFromPlaybackCredentials() {
        final var web = InnertubeClientRequestInfo.ofWebClient();
        final var tokens = new PoTokenResult("visitor", "player-token", "stream-token");
        web.clientInfo.visitorData = tokens.visitorData;
        final var body = YoutubeStreamHelper.buildWebPlayerRequest(Localization.DEFAULT,
                ContentCountry.DEFAULT, "video", web, "nonce", tokens.playerRequestPoToken, 21001);
        final var client = body.getObject("context").getObject("client");
        assertEquals("WEB", client.getString("clientName"));
        assertEquals("visitor", client.getString("visitorData"));
        assertEquals("video", body.getString("videoId"));
        assertEquals("nonce", body.getString("cpn"));
        final var playback = body.getObject("playbackContext").getObject("contentPlaybackContext");
        assertEquals(21001, playback.getInt("signatureTimestamp"));
        assertEquals("https://www.youtube.com/watch?v=video", playback.getString("referer"));
        assertEquals("player-token", body.getObject("serviceIntegrityDimensions")
                .getString("poToken"));
        assertFalse(JsonWriter.string(body).contains("stream-token"));
    }

    @Test
    void metadataRequestOmitsIntegrityFields() {
        final var body = YoutubeStreamHelper.buildWebPlayerRequest(Localization.DEFAULT,
                ContentCountry.DEFAULT, "video", InnertubeClientRequestInfo.ofWebClient(),
                null, null, null);
        assertFalse(body.has("playbackContext"));
        assertFalse(body.has("cpn"));
        assertFalse(body.has("serviceIntegrityDimensions"));
    }

    @Test
    void streamExposesPlaybackDataWithoutLoggingIt() {
        final var config = new SabrData("private-config", 1, "version");
        final var stream = new YoutubeSabrStream("WEB-SABR", List.of(), List.of(), List.of(),
                config, "stream-token", new DeliverySource() { });
        assertSame(config, stream.getSabrData());
        assertEquals("stream-token", stream.getPoToken());
        assertFalse(stream.toString().contains("stream-token"));
        assertFalse(stream.toString().contains("private-config"));
    }
}
