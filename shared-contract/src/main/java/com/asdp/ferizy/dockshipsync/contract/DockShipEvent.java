package com.asdp.ferizy.dockshipsync.contract;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDateTime;

public record DockShipEvent(
        @JsonProperty("event_id") String eventId,
        @JsonProperty("schema_version") int schemaVersion,
        @JsonProperty("event_type") DockShipEventType eventType,
        @JsonProperty("correlation_id") String correlationId,
        @JsonProperty("occurred_at") LocalDateTime occurredAt,
        @JsonProperty("source_updated_at") LocalDateTime sourceUpdatedAt,
        DockShipPayload data
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
}
