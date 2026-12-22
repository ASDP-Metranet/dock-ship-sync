package com.asdp.ferizy.dockshipsync.local;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Menangani event yang tidak akan pernah berhasil diproses: dicatat di inbox (bila event_id diketahui),
 * diteruskan ke error queue (bila dikonfigurasi), lalu pesan di-acknowledge agar tidak dikirim ulang terus-menerus.
 * Bila penerusan ke error queue gagal, exception dibiarkan naik sehingga pesan asli dikirim ulang dan tidak hilang.
 */
@Component
public class RejectedEventHandler {
    private static final Logger log = LoggerFactory.getLogger(RejectedEventHandler.class);
    private static final String UNKNOWN_AGGREGATE = "UNKNOWN";
    private static final String NOW_WIB = "CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))";

    private final JdbcTemplate jdbc;
    private final JmsTemplate jms;
    private final String errorQueue;

    RejectedEventHandler(JdbcTemplate jdbc, JmsTemplate jms, @Value("${sync.error-queue:}") String errorQueue) {
        this.jdbc = jdbc;
        this.jms = jms;
        this.errorQueue = errorQueue;
    }

    @Transactional
    public void reject(DockShipEvent event, String rawPayload, String reason) {
        String eventId = event == null ? null : event.eventId();
        String aggregateId = event == null || event.data() == null || event.data().id() == null
                ? UNKNOWN_AGGREGATE : event.data().id();
        String shortReason = abbreviate(reason, 500);

        log.error("Event dock_ship ditolak: event_id={}, dock_ship_id={}, reason={}", eventId, aggregateId, shortReason);

        if (eventId != null && eventId.length() <= 36) {
            try {
                jdbc.update("INSERT INTO integration_inbox(event_id,aggregate_id,status,processed_at,error_message) VALUES(?,?,'REJECTED',"
                        + NOW_WIB + ",?)",
                        eventId, abbreviate(aggregateId, 100), shortReason);
            } catch (DuplicateKeyException ignored) {
                // Event yang sama sudah pernah dicatat di inbox.
            }
        }
        if (!errorQueue.isBlank()) {
            jms.convertAndSend(errorQueue, rawPayload, msg -> {
                if (eventId != null) msg.setStringProperty("event_id", eventId);
                msg.setStringProperty("rejection_reason", shortReason);
                return msg;
            });
        }
    }

    private static String abbreviate(String s, int max) {
        if (s == null) return "unknown";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
