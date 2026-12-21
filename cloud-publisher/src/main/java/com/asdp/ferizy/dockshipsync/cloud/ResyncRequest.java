package com.asdp.ferizy.dockshipsync.cloud;

import java.time.LocalDateTime;

/**
 * Permintaan resync dock_ship: satu ID atau satu pelabuhan (branch_id + harbor_id, opsional updatedSince).
 */
public record ResyncRequest(
        String dockShipId,
        Integer branchId,
        Integer harborId,
        LocalDateTime updatedSince) {

    public boolean isSingleIdMode() {
        return dockShipId != null && !dockShipId.isBlank();
    }

    public void validate() {
        boolean singleId = isSingleIdMode();
        boolean validSingleId = singleId && branchId == null && harborId == null && updatedSince == null;
        boolean validHarbor = !singleId && branchId != null && harborId != null;
        if (!validSingleId && !validHarbor) {
            throw new IllegalArgumentException(
                    "Isi sync.resync.dock-ship-id ATAU sync.resync.branch-id + sync.resync.harbor-id (opsional sync.resync.updated-since)");
        }
    }
}
