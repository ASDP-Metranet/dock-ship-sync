package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

class ResyncCommandRunnerTest {

    @Test
    void executesSingleIdModeAndReturnsZero() {
        DockShipResyncService service = mock(DockShipResyncService.class);
        when(service.resync(any())).thenReturn(1);

        ResyncCommandRunner runner = new ResyncCommandRunner(
                mock(ConfigurableApplicationContext.class), service, " id-1 ", "", "", "");

        assertThat(runner.execute()).isEqualTo(0);
        verify(service).resync(new ResyncRequest("id-1", null, null, null));
    }

    @Test
    void executesHarborModeWithUpdatedSinceAndReturnsZero() {
        DockShipResyncService service = mock(DockShipResyncService.class);
        when(service.resync(any())).thenReturn(5);

        ResyncCommandRunner runner = new ResyncCommandRunner(
                mock(ConfigurableApplicationContext.class), service, "", " 1 ", "10", "2026-01-01T12:30:00");

        assertThat(runner.execute()).isEqualTo(0);
        verify(service).resync(new ResyncRequest(null, 1, 10, LocalDateTime.of(2026, 1, 1, 12, 30)));
    }

    @Test
    void returnsOneWhenBranchIdIsNotNumeric() {
        DockShipResyncService service = mock(DockShipResyncService.class);

        ResyncCommandRunner runner = new ResyncCommandRunner(
                mock(ConfigurableApplicationContext.class), service, "", "abc", "10", "");

        assertThat(runner.execute()).isEqualTo(1);
        verifyNoInteractions(service);
    }

    @Test
    void returnsOneWhenUpdatedSinceFormatIsInvalid() {
        DockShipResyncService service = mock(DockShipResyncService.class);

        ResyncCommandRunner runner = new ResyncCommandRunner(
                mock(ConfigurableApplicationContext.class), service, "", "1", "10", "2026/01/01");

        assertThat(runner.execute()).isEqualTo(1);
        verifyNoInteractions(service);
    }

    @Test
    void returnsOneWhenResyncServiceThrows() {
        DockShipResyncService service = mock(DockShipResyncService.class);
        when(service.resync(any())).thenThrow(new IllegalArgumentException("argumen tidak valid"));

        ResyncCommandRunner runner = new ResyncCommandRunner(
                mock(ConfigurableApplicationContext.class), service, "", "", "", "");

        assertThat(runner.execute()).isEqualTo(1);
    }
}
