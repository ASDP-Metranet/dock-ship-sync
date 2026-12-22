package com.asdp.ferizy.dockshipsync.cloud;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "sync.resync", name = "enabled", havingValue = "false", matchIfMissing = true)
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final String NOW_WIB = "CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))";

    record Message(String eventId, String destination, String payload, int retryCount) {}

    private final JdbcTemplate jdbc;
    private final JmsTemplate jms;
    private final int processingTimeoutSeconds;
    private final int maxRetries;

    OutboxPublisher(JdbcTemplate jdbc, JmsTemplate jms,
                    @Value("${sync.processing-timeout-seconds:300}") int processingTimeoutSeconds,
                    @Value("${sync.max-retries:20}") int maxRetries) {
        this.jdbc = jdbc;
        this.jms = jms;
        this.processingTimeoutSeconds = processingTimeoutSeconds;
        this.maxRetries = maxRetries;
    }

    @Scheduled(fixedDelayString = "${sync.publisher-delay-ms:1000}")
    public void publishBatch() {
        List<Message> rows = jdbc.query(
                "SELECT event_id,destination_queue,payload,retry_count FROM integration_outbox "
                        + "WHERE status IN ('PENDING','RETRY') AND next_attempt_at <= " + NOW_WIB
                        + " ORDER BY created_at FETCH FIRST 100 ROWS ONLY",
                (r, n) -> new Message(r.getString(1), r.getString(2), r.getString(3), r.getInt(4)));
        for (Message m : rows) {
            int claimed = jdbc.update(
                    "UPDATE integration_outbox SET status='PROCESSING',processing_started_at=" + NOW_WIB
                            + " WHERE event_id=? AND status IN ('PENDING','RETRY')",
                    m.eventId());
            if (claimed == 0) continue;
            try {
                jms.convertAndSend(m.destination(), m.payload(), msg -> {
                    msg.setStringProperty("event_id", m.eventId());
                    return msg;
                });
                jdbc.update("UPDATE integration_outbox SET status='PUBLISHED',published_at=" + NOW_WIB
                        + ",processing_started_at=NULL,last_error=NULL WHERE event_id=?",
                        m.eventId());
            } catch (Exception e) {
                int attempts = m.retryCount() + 1;
                if (attempts >= maxRetries) {
                    jdbc.update("UPDATE integration_outbox SET status='FAILED',retry_count=?,processing_started_at=NULL,last_error=? WHERE event_id=?",
                            attempts, abbreviate(e.getMessage()), m.eventId());
                    log.error("Event outbox event_id={} mencapai batas retry ({}), status FAILED: {}",
                            m.eventId(), maxRetries, abbreviate(e.getMessage()));
                    continue;
                }
                jdbc.update("UPDATE integration_outbox SET status='RETRY',retry_count=retry_count+1,processing_started_at=NULL,"
                        + "next_attempt_at=" + NOW_WIB + " + NUMTODSINTERVAL(LEAST(300, POWER(2, LEAST(retry_count + 1, 8))), 'SECOND'),"
                        + "last_error=? WHERE event_id=?",
                        abbreviate(e.getMessage()), m.eventId());
            }
        }
    }

    /**
     * Mengembalikan baris yang tertahan di PROCESSING lebih lama dari batas waktu (publisher mati setelah klaim)
     * ke RETRY. Pesan mungkin sudah sempat terkirim; duplikat ditangani oleh inbox di consumer.
     * Baris dengan processing_started_at NULL berasal dari klaim tanpa stempel waktu.
     */
    @Scheduled(fixedDelayString = "${sync.stuck-check-delay-ms:60000}")
    public void requeueStuck() {
        int requeued = jdbc.update(
                "UPDATE integration_outbox SET status='RETRY',processing_started_at=NULL,next_attempt_at=" + NOW_WIB
                        + ",last_error='Tertahan di PROCESSING melewati batas waktu, dijadwalkan ulang' "
                        + "WHERE status='PROCESSING' AND (processing_started_at IS NULL OR processing_started_at < "
                        + NOW_WIB + " - NUMTODSINTERVAL(?, 'SECOND'))",
                processingTimeoutSeconds);
        if (requeued > 0) log.warn("{} baris integration_outbox tertahan di PROCESSING dijadwalkan ulang", requeued);
    }

    private String abbreviate(String s) {
        if (s == null) return "unknown";
        return s.substring(0, Math.min(1000, s.length()));
    }
}
