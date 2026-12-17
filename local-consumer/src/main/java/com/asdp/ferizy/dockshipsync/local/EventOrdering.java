package com.asdp.ferizy.dockshipsync.local;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * Menentukan apakah sebuah event lebih lama dari versi yang sudah diterapkan.
 *
 * <p>Urutan utama memakai {@code source_updated_at}. Karena kolom tersebut nullable dan hanya
 * berpresisi detik, {@code occurred_at} (waktu event dibuat di cloud, presisi mikrodetik)
 * dipakai sebagai penentu ketika {@code source_updated_at} sama atau tidak tersedia.
 */
final class EventOrdering {

    record AppliedVersion(LocalDateTime sourceUpdatedAt, LocalDateTime occurredAt) {
        static final AppliedVersion NONE = new AppliedVersion(null, null);

        boolean exists() { return occurredAt != null; }
    }

    private EventOrdering() {}

    /** Presisi yang disimpan di kolom DATETIME(6). */
    static LocalDateTime normalize(LocalDateTime value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * @param eventUpdatedAt  {@code source_updated_at} pada event
     * @param eventOccurredAt {@code occurred_at} pada event
     * @param applied         versi terakhir yang tercatat di integration_sync_state
     * @param localUpdatedAt  {@code dock_ship.updated_at} lokal; hanya dipakai bila belum ada versi tercatat
     */
    static boolean isStale(LocalDateTime eventUpdatedAt, LocalDateTime eventOccurredAt,
                           AppliedVersion applied, LocalDateTime localUpdatedAt) {
        if (applied != null && applied.exists()) {
            if (eventUpdatedAt != null && applied.sourceUpdatedAt() != null) {
                int cmp = eventUpdatedAt.compareTo(applied.sourceUpdatedAt());
                if (cmp != 0) return cmp < 0;
            }
            LocalDateTime occurred = normalize(eventOccurredAt);
            return occurred != null && !occurred.isAfter(applied.occurredAt());
        }
        // Belum pernah ada event yang diterapkan: hanya tolak bila jelas lebih lama dari data lokal.
        return eventUpdatedAt != null && localUpdatedAt != null && eventUpdatedAt.isBefore(localUpdatedAt);
    }
}
