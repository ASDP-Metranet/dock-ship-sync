package com.asdp.ferizy.dockshipsync.cloud;
import com.asdp.ferizy.dockshipsync.contract.DockShipQueueName;

import org.springframework.stereotype.Component;

@Component
public class QueueRouter {
    public String destination(Integer branchId, Integer harborId) {
        return DockShipQueueName.from(branchId, harborId);
    }
}
