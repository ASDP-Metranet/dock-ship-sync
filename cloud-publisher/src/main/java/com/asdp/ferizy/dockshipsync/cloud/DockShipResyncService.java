package com.asdp.ferizy.dockshipsync.cloud;

import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import java.sql.Timestamp;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Layanan resync / initial load untuk memasukkan ulang baris dock_ship ke integration_outbox secara bertahap.
 */
@Service
public class DockShipResyncService {
    private static final Logger log = LoggerFactory.getLogger(DockShipResyncService.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final DockShipOutboxService outbox;
    private final int batchSize;

    public DockShipResyncService(
            JdbcTemplate jdbc,
            PlatformTransactionManager txManager,
            DockShipOutboxService outbox,
            @Value("${sync.resync.batch-size:500}") int batchSize) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.outbox = outbox;
        this.batchSize = batchSize;
    }

    public int resync(ResyncRequest request) {
        request.validate();
        if (request.isSingleIdMode()) {
            String id = request.dockShipId().trim();
            outbox.enqueueCurrentState(id, DockShipEventType.UPSERT);
            return 1;
        }

        int total = 0;
        String lastId = null;
        while (true) {
            String cursor = lastId;
            List<String> ids = tx.execute(status -> {
                List<String> batch = fetchBatch(request, cursor);
                for (String id : batch) {
                    outbox.enqueueCurrentState(id, DockShipEventType.UPSERT);
                }
                return batch;
            });

            if (ids == null || ids.isEmpty()) {
                break;
            }
            total += ids.size();
            lastId = ids.get(ids.size() - 1);
            log.info("Progres resync branch_id={}, harbor_id={}: {} baris diproses (id terakhir={})",
                    request.branchId(), request.harborId(), total, lastId);
        }
        return total;
    }

    private List<String> fetchBatch(ResyncRequest request, String lastId) {
        if (lastId == null) {
            if (request.updatedSince() == null) {
                return jdbc.queryForList(
                        "SELECT id FROM dock_ship WHERE branch_id = ? AND harbor_id = ? ORDER BY id FETCH FIRST ? ROWS ONLY",
                        String.class,
                        request.branchId(), request.harborId(), batchSize);
            }
            return jdbc.queryForList(
                    "SELECT id FROM dock_ship WHERE branch_id = ? AND harbor_id = ? AND COALESCE(updated_at, created_at) >= ? ORDER BY id FETCH FIRST ? ROWS ONLY",
                    String.class,
                    request.branchId(), request.harborId(), Timestamp.valueOf(request.updatedSince()), batchSize);
        }
        if (request.updatedSince() == null) {
            return jdbc.queryForList(
                    "SELECT id FROM dock_ship WHERE branch_id = ? AND harbor_id = ? AND id > ? ORDER BY id FETCH FIRST ? ROWS ONLY",
                    String.class,
                    request.branchId(), request.harborId(), lastId, batchSize);
        }
        return jdbc.queryForList(
                "SELECT id FROM dock_ship WHERE branch_id = ? AND harbor_id = ? AND id > ? AND COALESCE(updated_at, created_at) >= ? ORDER BY id FETCH FIRST ? ROWS ONLY",
                String.class,
                request.branchId(), request.harborId(), lastId, Timestamp.valueOf(request.updatedSince()), batchSize);
    }
}
