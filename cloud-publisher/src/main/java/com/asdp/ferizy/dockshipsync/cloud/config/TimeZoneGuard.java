package com.asdp.ferizy.dockshipsync.cloud.config;

import java.util.TimeZone;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Penjaga zona waktu (PLAN-2 K5): aplikasi menolak start bila zona waktu JVM tidak sama dengan
 * {@code sync.expected-time-zone}. Kolom DATETIME dan TIMESTAMP dibaca dan ditulis dalam zona waktu JVM,
 * jadi JVM yang berjalan di zona lain (mis. UTC) menggeser jam di payload event dan di checkpoint poller.
 * Penjaga ini sengaja tidak memanggil {@code TimeZone.setDefault(...)}: salah konfigurasi harus terlihat, bukan diperbaiki diam-diam.
 */
@Component
public class TimeZoneGuard {
    public TimeZoneGuard(@Value("${sync.expected-time-zone:Asia/Jakarta}") String expectedTimeZone) {
        check(TimeZone.getDefault().getID(), expectedTimeZone);
    }

    static void check(String jvmTimeZone, String expectedTimeZone) {
        if (!expectedTimeZone.equals(jvmTimeZone)) {
            throw new IllegalStateException("Aplikasi menolak start karena zona waktu JVM (" + jvmTimeZone
                    + ") tidak sama dengan sync.expected-time-zone (" + expectedTimeZone
                    + "). Jalankan JVM dengan -Duser.timezone=" + expectedTimeZone + ".");
        }
    }
}
