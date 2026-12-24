package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class ResyncRequestTest {

    @Test
    void acceptsSingleIdMode() {
        new ResyncRequest("id-1", null, null, null).validate();
    }

    @Test
    void acceptsHarborMode() {
        new ResyncRequest(null, 1, 10, null).validate();
        new ResyncRequest(" ", 1, 10, LocalDateTime.of(2026, 1, 1, 0, 0)).validate();
    }

    @Test
    void rejectsBothModes() {
        assertThatThrownBy(() -> new ResyncRequest("id-1", 1, 10, null).validate())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsHarborWithoutBranch() {
        assertThatThrownBy(() -> new ResyncRequest(null, null, 10, null).validate())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEmptyRequest() {
        assertThatThrownBy(() -> new ResyncRequest(null, null, null, null).validate())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sync.resync.dock-ship-id");
    }

    @Test
    void rejectsUpdatedSinceInSingleIdMode() {
        assertThatThrownBy(() -> new ResyncRequest("id-1", null, null, LocalDateTime.of(2026, 1, 1, 0, 0)).validate())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
