package com.asdp.ferizy.dockshipsync.local;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class DockShipEventValidatorTest {
    private static final SiteProperties SITE = new SiteProperties(1, 10);

    private static DockShipPayload payload(String id, Integer branch, Integer harbor) {
        return new DockShipPayload(id, branch, harbor, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static DockShipEvent event(String eventId, int schema, DockShipPayload data) {
        LocalDateTime now = LocalDateTime.now();
        return new DockShipEvent(eventId, schema, DockShipEventType.UPSERT, data == null ? null : data.id(), now, now, data);
    }

    @Test
    void acceptsEventForThisSite() {
        assertThatCode(() -> DockShipEventValidator.validate(event("e1", 1, payload("ds-1", 1, 10)), SITE))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsOtherHarbor() {
        assertThatThrownBy(() -> DockShipEventValidator.validate(event("e1", 1, payload("ds-1", 1, 11)), SITE))
                .isInstanceOf(RejectedEventException.class);
    }

    @Test
    void rejectsUnsupportedSchema() {
        assertThatThrownBy(() -> DockShipEventValidator.validate(event("e1", 2, payload("ds-1", 1, 10)), SITE))
                .isInstanceOf(RejectedEventException.class);
    }

    @Test
    void rejectsIncompleteEvent() {
        assertThatThrownBy(() -> DockShipEventValidator.validate(event(null, 1, payload("ds-1", 1, 10)), SITE))
                .isInstanceOf(RejectedEventException.class);
        assertThatThrownBy(() -> DockShipEventValidator.validate(event("e1", 1, null), SITE))
                .isInstanceOf(RejectedEventException.class);
        assertThatThrownBy(() -> DockShipEventValidator.validate(null, SITE))
                .isInstanceOf(RejectedEventException.class);
    }

    @Test
    void rejectsOversizedIds() {
        assertThatThrownBy(() -> DockShipEventValidator.validate(event("x".repeat(37), 1, payload("ds-1", 1, 10)), SITE))
                .isInstanceOf(RejectedEventException.class);
        assertThatThrownBy(() -> DockShipEventValidator.validate(event("e1", 1, payload("x".repeat(101), 1, 10)), SITE))
                .isInstanceOf(RejectedEventException.class);
    }
}
