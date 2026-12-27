package com.asdp.ferizy.dockshipsync.cloud;

import com.asdp.ferizy.dockshipsync.contract.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DockShipOutboxService {
    private static final String NOW_WIB = "CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))";
    private static final String INSERT_OUTBOX =
            "INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at,source_changed_at) "
                    + "VALUES(?,?,?,?,?,?,'PENDING'," + NOW_WIB + "," + NOW_WIB + ",?)";

    /** Event yang sudah dipetakan dan diserialisasi, siap ditulis ke outbox oleh {@link #enqueuePrepared}. */
    public record PreparedEvent(String eventId, String dockShipId, DockShipPayload data, String payloadJson) {}

    private final DockShipRepository dockShips; private final QueueRouter router; private final ObjectMapper json; private final JdbcTemplate jdbc;
    public DockShipOutboxService(DockShipRepository d, QueueRouter r, ObjectMapper j, JdbcTemplate jdbc) { this.dockShips=d; this.router=r; this.json=j; this.jdbc=jdbc; }
    @Transactional
    public String enqueueCurrentState(String dockShipId, DockShipEventType type) {
        DockShipPayload data=dockShips.findById(dockShipId).orElseThrow(() -> new IllegalArgumentException("dock_ship tidak ditemukan: "+dockShipId));
        String eventId=UUID.randomUUID().toString();
        DockShipEvent event=new DockShipEvent(eventId, DockShipEvent.CURRENT_SCHEMA_VERSION, type, dockShipId, LocalDateTime.now(), data.updatedAt(), data);
        try {
            jdbc.update(INSERT_OUTBOX, eventId,dockShipId,data.branchId(),data.harborId(),router.destination(data.branchId(),data.harborId()),json.writeValueAsString(event),sourceChangedAt(data));
            return eventId;
        } catch (Exception e) { throw new IllegalStateException("Gagal membuat outbox dock_ship",e); }
    }
    /**
     * Memetakan baris dock_ship dan menyerialisasi event TANPA transaksi sendiri. Dipisah dari penulisan outbox supaya
     * kesalahan isi baris tidak melewati proxy transaksional dan menandai transaksi pemanggil rollback-only (PLAN-2 K2).
     *
     * @throws RowContentException bila isi baris tidak bisa dipetakan atau JSON event gagal dibuat
     */
    public PreparedEvent prepareCurrentState(String dockShipId, DockShipEventType type) throws RowContentException {
        DockShipPayload data;
        try {
            data = dockShips.findById(dockShipId).orElseThrow(() -> new IllegalArgumentException("dock_ship tidak ditemukan: "+dockShipId));
        } catch (DataAccessException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof RowContentException content) {
                    throw content;
                }
            }
            throw e;
        }
        String eventId = UUID.randomUUID().toString();
        DockShipEvent event = new DockShipEvent(eventId, DockShipEvent.CURRENT_SCHEMA_VERSION, type, dockShipId, LocalDateTime.now(), data.updatedAt(), data);
        try {
            return new PreparedEvent(eventId, dockShipId, data, json.writeValueAsString(event));
        } catch (JsonProcessingException e) {
            throw new RowContentException("Gagal membuat JSON event dock_ship " + dockShipId + ": " + e.getOriginalMessage(), e);
        }
    }

    /** Menulis event yang sudah disiapkan ke outbox. Kesalahan di sini adalah kesalahan SQL, bukan isi baris. */
    @Transactional
    public String enqueuePrepared(PreparedEvent prepared) {
        DockShipPayload data = prepared.data();
        try {
            jdbc.update(INSERT_OUTBOX, prepared.eventId(), prepared.dockShipId(), data.branchId(), data.harborId(),
                    router.destination(data.branchId(), data.harborId()), prepared.payloadJson(), sourceChangedAt(data));
            return prepared.eventId();
        } catch (Exception e) { throw new IllegalStateException("Gagal membuat outbox dock_ship",e); }
    }

    private static SqlParameterValue sourceChangedAt(DockShipPayload data) {
        LocalDateTime changed = data.updatedAt() != null ? data.updatedAt() : data.createdAt();
        return new SqlParameterValue(Types.TIMESTAMP, changed == null ? null : Timestamp.valueOf(changed));
    }
}
