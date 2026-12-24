package com.asdp.ferizy.dockshipsync.contract;

public final class DockShipQueueName {
    private DockShipQueueName() {}

    public static String from(Integer branchId, Integer harborId) {
        if (branchId == null || harborId == null) {
            throw new IllegalArgumentException("branch_id dan harbor_id wajib untuk routing");
        }
        return "FERIZY.DOCK_SHIP.BRANCH.%03d.HARBOR.%03d".formatted(branchId, harborId);
    }
}
