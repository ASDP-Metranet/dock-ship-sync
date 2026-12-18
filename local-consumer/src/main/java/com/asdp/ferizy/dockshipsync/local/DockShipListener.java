package com.asdp.ferizy.dockshipsync.local;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jms.annotation.JmsListener;
import org.springframework.stereotype.Component;

@Component
public class DockShipListener {
    private final ObjectMapper json;
    private final DockShipSynchronizer synchronizer;
    private final RejectedEventHandler rejected;

    DockShipListener(ObjectMapper json, DockShipSynchronizer synchronizer, RejectedEventHandler rejected) {
        this.json = json;
        this.synchronizer = synchronizer;
        this.rejected = rejected;
    }

    @JmsListener(destination = "#{@dockShipQueueName}")
    public void receive(String payload) {
        DockShipEvent event;
        try {
            event = json.readValue(payload, DockShipEvent.class);
        } catch (JsonProcessingException e) {
            rejected.reject(null, payload, "Payload JSON tidak valid: " + e.getOriginalMessage());
            return;
        }
        try {
            synchronizer.synchronize(event);
        } catch (RejectedEventException e) {
            rejected.reject(event, payload, e.getMessage());
        }
        // Exception lain (database/JMS) sengaja tidak ditangkap: transaksi session di-rollback dan pesan dikirim ulang.
    }
}
