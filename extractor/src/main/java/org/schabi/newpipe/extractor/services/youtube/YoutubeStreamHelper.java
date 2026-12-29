package org.schabi.newpipe.extractor.services.youtube;

import com.grack.nanojson.JsonBuilder;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.utils.JsonUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.schabi.newpipe.extractor.NewPipe.getDownloader;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.CONTENT_CHECK_OK;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.CPN;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.DISABLE_PRETTY_PRINT_PARAMETER;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.RACY_CHECK_OK;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.VIDEO_ID;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.YOUTUBEI_V1_GAPIS_URL;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.YOUTUBEI_V1_URL;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.generateTParameter;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getClientVersion;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getValidJsonResponseBody;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getVisionOsUserAgent;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getYouTubeHeaders;
import static org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.prepareJsonBuilder;

public final class YoutubeStreamHelper {

    private static final String PLAYER = "player";

    private YoutubeStreamHelper() {
    }

    @Nonnull
    public static JsonObject getWebMetadataPlayerResponse(
            @Nonnull final Localization localization,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final String videoId) throws IOException, ExtractionException {
        final var web = InnertubeClientRequestInfo.ofWebClient();
        web.clientInfo.clientVersion = getClientVersion();
        final Map<String, List<String>> headers = getYouTubeHeaders();
        web.clientInfo.visitorData = YoutubeParsingHelper.getVisitorDataFromInnertube(
                web, localization, contentCountry, headers, YOUTUBEI_V1_URL, null, false);
        return requestWebPlayer(localization, contentCountry, videoId, web, headers,
                null, null, null);
    }

    /** Request WEB metadata and SABR in the same visitor session. */
    @Nonnull
    public static JsonObject getWebSabrPlayerResponse(
            @Nonnull final Localization localization,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final String videoId,
            @Nonnull final String version,
            @Nonnull final String cpn,
            @Nonnull final PoTokenResult tokens,
            final int signatureTimestamp) throws IOException, ExtractionException {
        final var web = InnertubeClientRequestInfo.ofWebClient();
        web.clientInfo.clientVersion = version;
        web.clientInfo.visitorData = tokens.visitorData;
        return requestWebPlayer(localization, contentCountry, videoId, web, getYouTubeHeaders(),
                cpn, tokens.playerRequestPoToken, signatureTimestamp);
    }

    @Nonnull
    private static JsonObject requestWebPlayer(
            @Nonnull final Localization localization,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final String videoId,
            @Nonnull final InnertubeClientRequestInfo web,
            @Nonnull final Map<String, List<String>> headers,
            @Nullable final String cpn,
            @Nullable final String playerToken,
            @Nullable final Integer signatureTimestamp) throws IOException, ExtractionException {
        final JsonObject request = buildWebPlayerRequest(localization, contentCountry, videoId,
                web, cpn, playerToken, signatureTimestamp);
        final byte[] body = JsonWriter.string(request).getBytes(StandardCharsets.UTF_8);
        final String url = YOUTUBEI_V1_URL + PLAYER + "?" + DISABLE_PRETTY_PRINT_PARAMETER
                + (playerToken == null
                ? "&$fields=microformat,videoDetails.thumbnail.thumbnails,videoDetails.videoId"
                : "");

        final var response = getDownloader().postWithContentTypeJson(
                url, headers, body, localization);
        if (playerToken != null) {
            // An error body may still contain valid-looking stream metadata.
            response.ensureSuccessResponseCode();
        }
        return JsonUtils.toJsonObject(getValidJsonResponseBody(response));
    }

    @Nonnull
    static JsonObject buildWebPlayerRequest(
            @Nonnull final Localization localization,
            @Nonnull final ContentCountry contentCountry,
            @Nonnull final String videoId,
            @Nonnull final InnertubeClientRequestInfo web,
            @Nullable final String cpn,
            @Nullable final String playerToken,
            @Nullable final Integer signatureTimestamp) {
        final JsonBuilder<JsonObject> builder = prepareJsonBuilder(localization, contentCountry,
                web, null);
        addVideoIdCpnAndOkChecks(builder, videoId, cpn);
        if (playerToken != null) {
            if (signatureTimestamp == null || signatureTimestamp <= 0) {
                throw new IllegalArgumentException("Expected a WEB player timestamp");
            }
            // Restore the playback context used by NewPipeExtractor's full WEB client.
            builder.object("playbackContext")
                    .object("contentPlaybackContext")
                    .value("signatureTimestamp", signatureTimestamp.intValue())
                    .value("referer", "https://www.youtube.com/watch?v=" + videoId)
                    .end().end();
            builder.object("serviceIntegrityDimensions").value("poToken", playerToken).end();
        }

        return builder.done();
    }

    public static JsonObject getVisionOsPlayerResponse(@Nonnull final ContentCountry contentCountry,
                                                       @Nonnull final Localization localization,
                                                       @Nonnull final String videoId,
                                                       @Nonnull final String cpn)
            throws IOException, ExtractionException {
        final InnertubeClientRequestInfo innertubeClientRequestInfo =
                InnertubeClientRequestInfo.ofVisionOsClient();

        final Map<String, List<String>> headers = Map.of("User-Agent",
                List.of(getVisionOsUserAgent(localization)), "X-Goog-Api-Format-Version",
                List.of("2"));

        // We must always pass a valid visitorData to get valid player responses, which needs to be
        // got from YouTube
        innertubeClientRequestInfo.clientInfo.visitorData =
                YoutubeParsingHelper.getVisitorDataFromInnertube(innertubeClientRequestInfo,
                localization, contentCountry, headers, YOUTUBEI_V1_URL, null, false);

        final JsonBuilder<JsonObject> builder = prepareJsonBuilder(localization, contentCountry,
                innertubeClientRequestInfo, null);

        addVideoIdCpnAndOkChecks(builder, videoId, cpn);

        final byte[] body = JsonWriter.string(builder.done())
                .getBytes(StandardCharsets.UTF_8);

        final String url = YOUTUBEI_V1_GAPIS_URL + PLAYER + "?" + DISABLE_PRETTY_PRINT_PARAMETER
                + "&t=" + generateTParameter() + "&id=" + videoId;

        return JsonUtils.toJsonObject(getValidJsonResponseBody(
                getDownloader().postWithContentTypeJson(url, headers, body, localization)));
    }

    private static void addVideoIdCpnAndOkChecks(@Nonnull final JsonBuilder<JsonObject> builder,
                                                 @Nonnull final String videoId,
                                                 @Nullable final String cpn) {
        builder.value(VIDEO_ID, videoId);

        if (cpn != null) {
            builder.value(CPN, cpn);
        }

        builder.value(CONTENT_CHECK_OK, true)
                .value(RACY_CHECK_OK, true);
    }
}
