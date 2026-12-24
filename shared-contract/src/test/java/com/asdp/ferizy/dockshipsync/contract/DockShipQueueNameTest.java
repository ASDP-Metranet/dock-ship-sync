package com.asdp.ferizy.dockshipsync.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class DockShipQueueNameTest {
    @Test
    void derivesQueueFromBranchAndHarbor() {
        assertEquals("FERIZY.DOCK_SHIP.BRANCH.007.HARBOR.125", DockShipQueueName.from(7, 125));
    }

    @Test
    void rejectsMissingRoutingValue() {
        assertThrows(IllegalArgumentException.class, () -> DockShipQueueName.from(1, null));
    }
}
