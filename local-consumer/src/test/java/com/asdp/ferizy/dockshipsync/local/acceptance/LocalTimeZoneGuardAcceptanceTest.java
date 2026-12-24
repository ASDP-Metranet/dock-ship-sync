package com.asdp.ferizy.dockshipsync.local.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.local.LocalConsumerApplication;
import com.asdp.ferizy.dockshipsync.local.OracleTestDatabase;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Tes penerimaan PLAN-2 K5: aplikasi menolak start bila zona waktu JVM tidak sama dengan sync.expected-time-zone. */
@Testcontainers
class LocalTimeZoneGuardAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_LOCAL_TZ");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @Test
    void refusesToStartWithWrongTimeZone() {
        ConfigurableApplicationContext context = null;
        Throwable thrown = null;
        try {
            context = new SpringApplicationBuilder(LocalConsumerApplication.class)
                    .web(WebApplicationType.NONE)
                    // Argumen baris perintah dipakai karena prioritasnya mengalahkan application.yml;
                    // properties() di builder hanya properti bawaan berprioritas terendah.
                    .run(
                            "--spring.datasource.url=" + DB.url(),
                            "--spring.datasource.username=" + DB.user(),
                            "--spring.datasource.password=" + DB.password(),
                            "--spring.sql.init.mode=always",
                            "--spring.sql.init.separator=/",
                            "--spring.sql.init.schema-locations=" + OracleTestDatabase.ALL_SCRIPTS,
                            "--site.branch-id=1",
                            "--site.harbor-id=10",
                            "--jms.jndi.initial-context-factory=org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory",
                            "--jms.jndi.provider-url=tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616),
                            "--jms.jndi.connection-factory=ConnectionFactory",
                            "--sync.expected-time-zone=Pacific/Kiritimati");
        } catch (Throwable e) {
            thrown = e;
        } finally {
            if (context != null) {
                context.close();
            }
        }

        assertThat(thrown).as("aplikasi seharusnya menolak start karena zona waktu JVM berbeda").isNotNull();
        StringBuilder chain = new StringBuilder();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            chain.append(t.getMessage()).append('\n');
        }
        assertThat(chain.toString()).contains("zona waktu");
    }
}
