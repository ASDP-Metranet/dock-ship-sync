package com.asdp.ferizy.dockshipsync.cloud;

import com.asdp.ferizy.dockshipsync.contract.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DockShipOutboxService {
    private final DockShipRepository dockShips; private final QueueRouter router; private final ObjectMapper json; private final JdbcTemplate jdbc;
    public DockShipOutboxService(DockShipRepository d, QueueRouter r, ObjectMapper j, JdbcTemplate jdbc) { this.dockShips=d; this.router=r; this.json=j; this.jdbc=jdbc; }
    @Transactional
    public String enqueueCurrentState(String dockShipId, DockShipEventType type) {
        DockShipPayload data=dockShips.findById(dockShipId).orElseThrow(() -> new IllegalArgumentException("dock_ship tidak ditemukan: "+dockShipId));
        String eventId=UUID.randomUUID().toString();
        DockShipEvent event=new DockShipEvent(eventId, DockShipEvent.CURRENT_SCHEMA_VERSION, type, dockShipId, LocalDateTime.now(), data.updatedAt(), data);
        try {
            jdbc.update("INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at) VALUES(?,?,?,?,?,?, 'PENDING',NOW(),NOW())", eventId,dockShipId,data.branchId(),data.harborId(),router.destination(data.branchId(),data.harborId()),json.writeValueAsString(event));
            return eventId;
        } catch (Exception e) { throw new IllegalStateException("Gagal membuat outbox dock_ship",e); }
    }
}
