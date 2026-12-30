package org.schabi.newpipe.extractor.services.youtube;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Optional, process-local observations about an ordinary streaming proof. Neither the local
 * lifetime nor the generation outcome is evidence of server acceptance or SABR-specific scope.
 * Contains no proof, visitor identity, or server payload.
 */
public final class PoTokenDiagnostics {
    public enum Origin {
        FRESH, REUSED, RECOVERED
    }

    /** Read-only WebView API configuration, not a token or a server verdict. */
    public enum WebViewIntegrityConfig {
        NOT_MEASURED, UNSUPPORTED, QUERY_FAILED, ORIGIN_OVERRIDES_PRESENT,
        DEFAULT_ENABLED, DEFAULT_WITHOUT_APP_IDENTITY, DEFAULT_DISABLED, DEFAULT_OTHER
    }

    private final Origin origin;
    private final WebViewIntegrityConfig webViewIntegrityConfig;
    private final long generatedAtNanos;
    @Nullable
    private final Long localExpiryEpochMs;

    public PoTokenDiagnostics(@Nonnull final Origin origin,
                              final long generatedAtNanos,
                              @Nullable final Long localExpiryEpochMs) {
        this(origin, generatedAtNanos, localExpiryEpochMs, WebViewIntegrityConfig.NOT_MEASURED);
    }

    public PoTokenDiagnostics(@Nonnull final Origin origin,
                              final long generatedAtNanos,
                              @Nullable final Long localExpiryEpochMs,
                              @Nonnull final WebViewIntegrityConfig webViewIntegrityConfig) {
        this.origin = Objects.requireNonNull(origin);
        this.webViewIntegrityConfig = Objects.requireNonNull(webViewIntegrityConfig);
        this.generatedAtNanos = generatedAtNanos;
        this.localExpiryEpochMs = localExpiryEpochMs;
    }

    /**
     * Relative durations and local capability only; a negative remaining lifetime means expired.
     *
     * @param origin whether the streaming proof was generated, reused or recovered
     * @param ageMs monotonic milliseconds since generation, or -1 if unavailable
     * @param localRemainingMs signed milliseconds to the local safety-margin deadline,
     *                         or null if unavailable
     * @param webViewIntegrityConfig observed configuration, not an attestation verdict
     */
    public record Snapshot(Origin origin, long ageMs, @Nullable Long localRemainingMs,
                           WebViewIntegrityConfig webViewIntegrityConfig) {
        public Snapshot(final Origin origin, final long ageMs,
                        @Nullable final Long localRemainingMs) {
            this(origin, ageMs, localRemainingMs, WebViewIntegrityConfig.NOT_MEASURED);
        }
    }

    public Snapshot snapshot() {
        return snapshot(System.nanoTime(), System.currentTimeMillis());
    }

    public Snapshot snapshot(final long nowNanos, final long nowEpochMs) {
        final long ageNanos = nowNanos - generatedAtNanos;
        return new Snapshot(origin,
                ageNanos < 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(ageNanos),
                localExpiryEpochMs == null ? null : localExpiryEpochMs - nowEpochMs,
                webViewIntegrityConfig);
    }
}
