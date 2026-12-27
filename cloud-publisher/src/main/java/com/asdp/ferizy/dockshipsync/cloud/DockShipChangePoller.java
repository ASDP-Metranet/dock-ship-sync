package com.asdp.ferizy.dockshipsync.cloud;

import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import java.sql.Timestamp;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Memantau perubahan tabel dock_ship dan memasukkannya ke outbox lewat dua jalur:
 * jalur dock_ship membaca pasangan (updated_at, id), jalur dock_ship_created membaca pasangan (created_at, id)
 * untuk baris yang updated_at-nya masih NULL (baris baru yang belum pernah diubah).
 */
@Component
@ConditionalOnProperty(prefix = "sync.poller", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DockShipChangePoller {
    public static final String POLLER_NAME = "dock_ship";
    public static final String CREATED_POLLER_NAME = "dock_ship_created";
    public static final String NO_DATE_POLLER_NAME = "dock_ship_no_date";
    private static final String NOW_WIB = "CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))";
    private static final String NO_DATE_ERROR_MESSAGE =
            "updated_at dan created_at kosong; baris tidak terbaca poller, kirim lewat resync per id";

    private static final String SELECT_BY_UPDATED_AT =
            "SELECT id, updated_at AS changed_at, branch_id, harbor_id FROM dock_ship "
                    + "WHERE updated_at <= " + NOW_WIB + " - NUMTODSINTERVAL(?, 'SECOND') "
                    + "  AND (updated_at > ? OR (updated_at = ? AND id > ?)) "
                    + "ORDER BY updated_at, id FETCH FIRST ? ROWS ONLY";
    private static final String SELECT_BY_CREATED_AT =
            "SELECT id, created_at AS changed_at, branch_id, harbor_id FROM dock_ship "
                    + "WHERE updated_at IS NULL AND created_at <= " + NOW_WIB + " - NUMTODSINTERVAL(?, 'SECOND') "
                    + "  AND (created_at > ? OR (created_at = ? AND id > ?)) "
                    + "ORDER BY created_at, id FETCH FIRST ? ROWS ONLY";
    private static final String RESCAN_BY_UPDATED_AT =
            "SELECT d.id, d.updated_at AS changed_at, d.branch_id, d.harbor_id FROM dock_ship d "
                    + "WHERE d.updated_at > " + NOW_WIB + " - NUMTODSINTERVAL(?, 'SECOND') "
                    + "  AND (d.updated_at < ? OR (d.updated_at = ? AND d.id <= ?)) "
                    + "  AND d.branch_id IS NOT NULL AND d.harbor_id IS NOT NULL "
                    + "  AND NOT EXISTS (SELECT 1 FROM integration_outbox o WHERE o.aggregate_id = d.id AND o.source_changed_at = d.updated_at) "
                    + "  AND NOT EXISTS (SELECT 1 FROM integration_poll_error e WHERE e.dock_ship_id = d.id AND e.source_changed_at = d.updated_at) "
                    + "ORDER BY d.updated_at, d.id FETCH FIRST ? ROWS ONLY";
    private static final String RESCAN_BY_CREATED_AT =
            "SELECT d.id, d.created_at AS changed_at, d.branch_id, d.harbor_id FROM dock_ship d "
                    + "WHERE d.updated_at IS NULL "
                    + "  AND d.created_at > " + NOW_WIB + " - NUMTODSINTERVAL(?, 'SECOND') "
                    + "  AND (d.created_at < ? OR (d.created_at = ? AND d.id <= ?)) "
                    + "  AND d.branch_id IS NOT NULL AND d.harbor_id IS NOT NULL "
                    + "  AND NOT EXISTS (SELECT 1 FROM integration_outbox o WHERE o.aggregate_id = d.id AND o.source_changed_at = d.created_at) "
                    + "  AND NOT EXISTS (SELECT 1 FROM integration_poll_error e WHERE e.dock_ship_id = d.id AND e.source_changed_at = d.created_at) "
                    + "ORDER BY d.created_at, d.id FETCH FIRST ? ROWS ONLY";
    private static final String SELECT_NO_DATE_ROWS =
            "SELECT d.id FROM dock_ship d "
                    + "WHERE d.updated_at IS NULL AND d.created_at IS NULL "
                    + "  AND NOT EXISTS (SELECT 1 FROM integration_poll_error e WHERE e.dock_ship_id = d.id AND e.poller_name = '"
                    + NO_DATE_POLLER_NAME + "') "
                    + "ORDER BY d.id FETCH FIRST ? ROWS ONLY";

    private static final Logger log = LoggerFactory.getLogger(DockShipChangePoller.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final DockShipOutboxService outbox;
    private final int lagSeconds;
    private final int batchSize;
    private final int rescanSeconds;

    public DockShipChangePoller(
            JdbcTemplate jdbc,
            PlatformTransactionManager txManager,
            DockShipOutboxService outbox,
            @Value("${sync.poller.lag-seconds:10}") int lagSeconds,
            @Value("${sync.poller.batch-size:500}") int batchSize,
            @Value("${sync.poller.rescan-seconds:300}") int rescanSeconds) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.outbox = outbox;
        this.lagSeconds = lagSeconds;
        this.batchSize = batchSize;
        this.rescanSeconds = Math.max(0, rescanSeconds);
    }

    @Scheduled(fixedDelayString = "${sync.poller.delay-ms:5000}")
    public void scheduledPoll() {
        try {
            int enqueued = pollOnce();
            if (enqueued > 0) {
                log.info("Poller dock_ship membuat {} event outbox (jalur dock_ship dan dock_ship_created)", enqueued);
            }
        } catch (RuntimeException e) {
            log.error("Gagal menjalankan siklus poller dock_ship", e);
        }
    }

    /** Menjalankan kedua jalur beserta baca ulang dan deteksi baris tanpa tanggal; mengembalikan jumlah event outbox yang dibuat. */
    public int pollOnce() {
        return pollStream(POLLER_NAME, SELECT_BY_UPDATED_AT, RESCAN_BY_UPDATED_AT, false)
                + pollStream(CREATED_POLLER_NAME, SELECT_BY_CREATED_AT, RESCAN_BY_CREATED_AT, true);
    }

    private int pollStream(String pollerName, String selectSql, String rescanSql, boolean detectNoDate) {
        // Inisialisasi checkpoint di luar transaksi poll agar INSERT tidak bentrok kunci dengan FOR UPDATE.
        try {
            jdbc.update(
                    "INSERT INTO integration_poll_checkpoint(poller_name,last_updated_at,last_id,updated_at) "
                            + "VALUES(?, " + NOW_WIB + " - NUMTODSINTERVAL(?, 'SECOND'), ' ', " + NOW_WIB + ")",
                    pollerName, lagSeconds);
        } catch (DuplicateKeyException ignored) {
            // Checkpoint sudah ada.
        }

        Integer count = tx.execute(status -> {
            Checkpoint cp = jdbc.queryForObject(
                    "SELECT last_updated_at, last_id FROM integration_poll_checkpoint WHERE poller_name = ? FOR UPDATE",
                    (rs, rowNum) -> new Checkpoint(rs.getTimestamp("last_updated_at"), rs.getString("last_id")),
                    pollerName);

            List<ChangedRow> rows = jdbc.query(
                    selectSql,
                    (rs, rowNum) -> new ChangedRow(
                            rs.getString("id"),
                            rs.getTimestamp("changed_at"),
                            rs.getObject("branch_id"),
                            rs.getObject("harbor_id")),
                    lagSeconds, cp.lastUpdatedAt(), cp.lastUpdatedAt(), cp.lastId(), batchSize);

            int enqueued = 0;
            if (!rows.isEmpty()) {
                for (ChangedRow row : rows) {
                    if (row.branchId() == null || row.harborId() == null) {
                        log.warn("Melewati baris dock_ship tanpa routing lengkap: poller={}, id={}, changed_at={}",
                                pollerName, row.id(), row.changedAt());
                        continue;
                    }
                    if (enqueueRow(pollerName, row)) {
                        enqueued++;
                    }
                }

                ChangedRow last = rows.get(rows.size() - 1);
                jdbc.update(
                        "UPDATE integration_poll_checkpoint SET last_updated_at = ?, last_id = ?, updated_at = " + NOW_WIB
                                + " WHERE poller_name = ?",
                        last.changedAt(), last.id(), pollerName);
                cp = new Checkpoint(last.changedAt(), last.id());
            }

            if (rescanSeconds > 0) {
                List<ChangedRow> rescanRows = jdbc.query(
                        rescanSql,
                        (rs, rowNum) -> new ChangedRow(
                                rs.getString("id"),
                                rs.getTimestamp("changed_at"),
                                rs.getObject("branch_id"),
                                rs.getObject("harbor_id")),
                        lagSeconds + rescanSeconds, cp.lastUpdatedAt(), cp.lastUpdatedAt(), cp.lastId(), batchSize);
                for (ChangedRow row : rescanRows) {
                    if (enqueueRow(pollerName, row)) {
                        log.info("Baca ulang menemukan baris yang commit terlambat: poller={}, id={}, changed_at={}",
                                pollerName, row.id(), row.changedAt());
                        enqueued++;
                    }
                }
            }

            if (detectNoDate) {
                recordNoDateRows();
            }

            return enqueued;
        });

        return count == null ? 0 : count;
    }

    private boolean enqueueRow(String pollerName, ChangedRow row) {
        DockShipOutboxService.PreparedEvent prepared;
        try {
            prepared = outbox.prepareCurrentState(row.id(), DockShipEventType.UPSERT);
        } catch (RowContentException e) {
            recordPollError(pollerName, row, e);
            return false;
        }
        outbox.enqueuePrepared(prepared);
        return true;
    }

    /** Mencatat baris dock_ship tanpa updated_at dan created_at sekali ke integration_poll_error (PLAN-6 K4). */
    private void recordNoDateRows() {
        List<String> ids = jdbc.queryForList(SELECT_NO_DATE_ROWS, String.class, batchSize);
        for (String id : ids) {
            log.warn("Baris dock_ship tanpa updated_at dan created_at tidak terbaca poller: id={}", id);
            jdbc.update(
                    "INSERT INTO integration_poll_error(poller_name,dock_ship_id,source_changed_at,error_message,created_at) "
                            + "VALUES(?,?,NULL,?," + NOW_WIB + ")",
                    NO_DATE_POLLER_NAME, id, NO_DATE_ERROR_MESSAGE);
        }
    }

    /** Mencatat baris rusak lalu melewatinya; checkpoint tetap maju sehingga baris ini tidak dibaca ulang. */
    private void recordPollError(String pollerName, ChangedRow row, RowContentException e) {
        log.warn("Melewati baris dock_ship rusak: poller={}, id={}, changed_at={}, sebab={}",
                pollerName, row.id(), row.changedAt(), e.getMessage());
        String message = e.getMessage() == null ? e.getClass().getName() : e.getMessage();
        jdbc.update(
                "INSERT INTO integration_poll_error(poller_name,dock_ship_id,source_changed_at,error_message,created_at) "
                        + "VALUES(?,?,?,?," + NOW_WIB + ")",
                pollerName, row.id(), row.changedAt(), message.substring(0, Math.min(1000, message.length())));
    }

    private record Checkpoint(Timestamp lastUpdatedAt, String lastId) {}

    private record ChangedRow(String id, Timestamp changedAt, Object branchId, Object harborId) {}
}
