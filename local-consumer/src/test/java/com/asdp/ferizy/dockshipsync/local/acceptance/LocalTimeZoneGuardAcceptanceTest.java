package com.asdp.ferizy.dockshipsync.local.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.local.LocalConsumerApplication;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Tes penerimaan PLAN-2 K5: aplikasi menolak start bila zona waktu JVM tidak sama dengan sync.expected-time-zone. */
@Testcontainers
class LocalTimeZoneGuardAcceptanceTest {
    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0").withDatabaseName("Core_ticketing")
            .withEnv("TZ", "Asia/Jakarta");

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
                            "--spring.datasource.url=" + mysql.getJdbcUrl(),
                            "--spring.datasource.username=" + mysql.getUsername(),
                            "--spring.datasource.password=" + mysql.getPassword(),
                            "--spring.sql.init.mode=always",
                            "--spring.sql.init.schema-locations=classpath:test-dock-ship-schema.sql,"
                                    + "classpath:db/migration/V1__create_integration_inbox.sql,"
                                    + "classpath:db/migration/V2__add_sync_state_and_inbox_error.sql",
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
