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

    private final Origin origin;
    private final long generatedAtNanos;
    @Nullable
    private final Long localExpiryEpochMs;

    public PoTokenDiagnostics(@Nonnull final Origin origin,
                              final long generatedAtNanos,
                              @Nullable final Long localExpiryEpochMs) {
        this.origin = Objects.requireNonNull(origin);
        this.generatedAtNanos = generatedAtNanos;
        this.localExpiryEpochMs = localExpiryEpochMs;
    }

    /**
     * Relative durations only; a negative remaining lifetime means locally expired.
     *
     * @param origin whether the streaming proof was generated, reused or recovered
     * @param ageMs monotonic milliseconds since generation, or -1 if unavailable
     * @param localRemainingMs signed milliseconds to the local safety-margin deadline,
     *                         or null if unavailable
     */
    public record Snapshot(Origin origin, long ageMs, @Nullable Long localRemainingMs) {
    }

    public Snapshot snapshot() {
        return snapshot(System.nanoTime(), System.currentTimeMillis());
    }

    public Snapshot snapshot(final long nowNanos, final long nowEpochMs) {
        final long ageNanos = nowNanos - generatedAtNanos;
        return new Snapshot(origin,
                ageNanos < 0 ? -1 : TimeUnit.NANOSECONDS.toMillis(ageNanos),
                localExpiryEpochMs == null ? null : localExpiryEpochMs - nowEpochMs);
    }
}
