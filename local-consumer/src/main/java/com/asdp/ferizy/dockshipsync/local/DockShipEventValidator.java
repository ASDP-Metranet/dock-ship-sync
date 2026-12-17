package com.asdp.ferizy.dockshipsync.local;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import java.util.Objects;

final class DockShipEventValidator {
    private static final int MAX_EVENT_ID_LENGTH = 36;
    private static final int MAX_AGGREGATE_ID_LENGTH = 100;

    private DockShipEventValidator() {}

    static void validate(DockShipEvent e, SiteProperties site) {
        if (e == null || e.data() == null || e.eventId() == null || e.data().id() == null || e.eventType() == null)
            throw new RejectedEventException("Event dock_ship tidak lengkap");
        if (e.eventId().length() > MAX_EVENT_ID_LENGTH)
            throw new RejectedEventException("event_id melebihi " + MAX_EVENT_ID_LENGTH + " karakter");
        if (e.data().id().length() > MAX_AGGREGATE_ID_LENGTH)
            throw new RejectedEventException("dock_ship.id melebihi " + MAX_AGGREGATE_ID_LENGTH + " karakter");
        if (e.schemaVersion() != DockShipEvent.CURRENT_SCHEMA_VERSION)
            throw new RejectedEventException("Schema version tidak didukung: " + e.schemaVersion());
        if (!Objects.equals(site.branchId(), e.data().branchId()) || !Objects.equals(site.harborId(), e.data().harborId()))
            throw new RejectedEventException("Event ditujukan ke pelabuhan lain: branch_id=" + e.data().branchId()
                    + ", harbor_id=" + e.data().harborId());
    }
}
