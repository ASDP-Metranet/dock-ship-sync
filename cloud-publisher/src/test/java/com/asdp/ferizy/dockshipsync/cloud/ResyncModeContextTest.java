package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.config.JmsConfig;
import com.asdp.ferizy.dockshipsync.cloud.config.SchedulingConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ResyncModeContextTest {

    @Test
    void resyncModeDoesNotLoadJmsOrOutboxPublisherOrScheduling() {
        new ApplicationContextRunner()
                .withUserConfiguration(JmsConfig.class, OutboxPublisher.class, SchedulingConfig.class)
                .withPropertyValues("sync.resync.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(JmsConfig.class);
                    assertThat(context).doesNotHaveBean(OutboxPublisher.class);
                    assertThat(context).doesNotHaveBean(SchedulingConfig.class);
                });
    }
}
