package com.asdp.ferizy.dockshipsync.local;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.local.EventOrdering.AppliedVersion;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class EventOrderingTest {
    private static final LocalDateTime T10 = LocalDateTime.of(2026, 12, 8, 10, 0, 0);
    private static final LocalDateTime T11 = T10.plusSeconds(1);

    @Test
    void appliesNewerSourceUpdatedAt() {
        var applied = new AppliedVersion(T10, T10.plusNanos(500_000));
        assertThat(EventOrdering.isStale(T11, T10, applied, null)).isFalse();
    }

    @Test
    void ignoresOlderSourceUpdatedAtEvenWithLaterOccurredAt() {
        var applied = new AppliedVersion(T11, T11);
        assertThat(EventOrdering.isStale(T10, T11.plusSeconds(5), applied, null)).isTrue();
    }

    @Test
    void sameSecondUpdateIsAppliedWhenOccurredLater() {
        var applied = new AppliedVersion(T10, T10.plusNanos(100_000));
        assertThat(EventOrdering.isStale(T10, T10.plusNanos(200_000), applied, null)).isFalse();
    }

    @Test
    void sameSecondUpdateIsIgnoredWhenOccurredEarlier() {
        var applied = new AppliedVersion(T10, T10.plusNanos(200_000));
        assertThat(EventOrdering.isStale(T10, T10.plusNanos(100_000), applied, null)).isTrue();
    }

    @Test
    void fallsBackToOccurredAtWhenUpdatedAtIsNull() {
        var applied = new AppliedVersion(null, T10);
        assertThat(EventOrdering.isStale(null, T11, applied, null)).isFalse();
        assertThat(EventOrdering.isStale(null, T10, applied, null)).isTrue();
    }

    @Test
    void comparesAtStoredMicrosecondPrecision() {
        var applied = new AppliedVersion(T10, T10.plusNanos(1_000));
        // 1_999 ns dipotong menjadi 1 µs: sama dengan yang tersimpan, jadi dianggap bukan lebih baru.
        assertThat(EventOrdering.isStale(T10, T10.plusNanos(1_999), applied, null)).isTrue();
    }

    @Test
    void withoutAppliedVersionOnlyRejectsStrictlyOlderThanLocalRow() {
        assertThat(EventOrdering.isStale(T10, T10, AppliedVersion.NONE, T11)).isTrue();
        assertThat(EventOrdering.isStale(T10, T10, AppliedVersion.NONE, T10)).isFalse();
        assertThat(EventOrdering.isStale(T11, T10, AppliedVersion.NONE, T10)).isFalse();
        assertThat(EventOrdering.isStale(null, T10, AppliedVersion.NONE, T11)).isFalse();
        assertThat(EventOrdering.isStale(T10, T10, AppliedVersion.NONE, null)).isFalse();
    }
}
