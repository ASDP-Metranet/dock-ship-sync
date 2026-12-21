package com.asdp.ferizy.dockshipsync.cloud;

import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import java.sql.Timestamp;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Memantau perubahan tabel dock_ship berdasarkan pasangan (updated_at, id) dan memasukkannya ke outbox.
 */
@Component
@ConditionalOnProperty(prefix = "sync.poller", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DockShipChangePoller {
    public static final String POLLER_NAME = "dock_ship";

    private static final Logger log = LoggerFactory.getLogger(DockShipChangePoller.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final DockShipOutboxService outbox;
    private final int lagSeconds;
    private final int batchSize;

    public DockShipChangePoller(
            JdbcTemplate jdbc,
            PlatformTransactionManager txManager,
            DockShipOutboxService outbox,
            @Value("${sync.poller.lag-seconds:10}") int lagSeconds,
            @Value("${sync.poller.batch-size:500}") int batchSize) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.outbox = outbox;
        this.lagSeconds = lagSeconds;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${sync.poller.delay-ms:5000}")
    public void scheduledPoll() {
        try {
            int enqueued = pollOnce();
            if (enqueued > 0) {
                log.info("Poller dock_ship membuat {} event outbox", enqueued);
            }
        } catch (RuntimeException e) {
            log.error("Gagal menjalankan siklus poller dock_ship", e);
        }
    }

    public int pollOnce() {
        // Inisialisasi checkpoint di luar transaksi poll agar INSERT IGNORE tidak bentrok kunci dengan FOR UPDATE.
        jdbc.update(
                "INSERT IGNORE INTO integration_poll_checkpoint(poller_name,last_updated_at,last_id,updated_at) "
                        + "VALUES(?, DATE_SUB(NOW(), INTERVAL ? SECOND), '', NOW())",
                POLLER_NAME, lagSeconds);

        Integer count = tx.execute(status -> {
            Checkpoint cp = jdbc.queryForObject(
                    "SELECT last_updated_at, last_id FROM integration_poll_checkpoint WHERE poller_name = ? FOR UPDATE",
                    (rs, rowNum) -> new Checkpoint(rs.getTimestamp("last_updated_at"), rs.getString("last_id")),
                    POLLER_NAME);

            List<ChangedRow> rows = jdbc.query(
                    "SELECT id, updated_at, branch_id, harbor_id FROM dock_ship "
                            + "WHERE updated_at <= DATE_SUB(NOW(), INTERVAL ? SECOND) "
                            + "  AND (updated_at > ? OR (updated_at = ? AND id > ?)) "
                            + "ORDER BY updated_at, id LIMIT ?",
                    (rs, rowNum) -> new ChangedRow(
                            rs.getString("id"),
                            rs.getTimestamp("updated_at"),
                            rs.getObject("branch_id"),
                            rs.getObject("harbor_id")),
                    lagSeconds, cp.lastUpdatedAt(), cp.lastUpdatedAt(), cp.lastId(), batchSize);

            if (rows.isEmpty()) {
                return 0;
            }

            int enqueued = 0;
            for (ChangedRow row : rows) {
                if (row.branchId() == null || row.harborId() == null) {
                    log.warn("Melewati baris dock_ship tanpa routing lengkap: id={}, updated_at={}",
                            row.id(), row.updatedAt());
                    continue;
                }
                outbox.enqueueCurrentState(row.id(), DockShipEventType.UPSERT);
                enqueued++;
            }

            ChangedRow last = rows.get(rows.size() - 1);
            jdbc.update(
                    "UPDATE integration_poll_checkpoint SET last_updated_at = ?, last_id = ?, updated_at = NOW() "
                            + "WHERE poller_name = ?",
                    last.updatedAt(), last.id(), POLLER_NAME);

            return enqueued;
        });

        return count == null ? 0 : count;
    }

    private record Checkpoint(Timestamp lastUpdatedAt, String lastId) {}

    private record ChangedRow(String id, Timestamp updatedAt, Object branchId, Object harborId) {}
}
