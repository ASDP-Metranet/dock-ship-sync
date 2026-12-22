package com.asdp.ferizy.dockshipsync.local.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import com.asdp.ferizy.dockshipsync.local.LocalConsumerApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jms.core.JmsTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Tes penerimaan TASK-4: mode koneksi langsung ke broker JMS di local-consumer tanpa JNDI. */
@Testcontainers
class LocalDirectConnectionModeAcceptanceTest {
    private static final String QUEUE = "FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010";
    private static final String ARTEMIS_DIRECT_FACTORY =
            "org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 8, 10, 0, 0);

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("Core_ticketing")
            .withEnv("TZ", "Asia/Jakarta");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    private static String brokerUrl() {
        return "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616);
    }

    @Test
    void consumesInDirectModeWithoutJndi() throws Exception {
        ConfigurableApplicationContext context = null;
        Throwable thrown = null;
        try {
            try {
                context = new SpringApplicationBuilder(LocalConsumerApplication.class)
                        .web(WebApplicationType.NONE)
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
                                "--jms.jndi.initial-context-factory=",
                                "--jms.jndi.provider-url=",
                                "--jms.jndi.connection-factory=",
                                "--jms.username=",
                                "--jms.password=",
                                "--jms.connection-factory-class=" + ARTEMIS_DIRECT_FACTORY,
                                "--jms.server-url=" + brokerUrl());
            } catch (Throwable e) {
                thrown = e;
            }

            assertThat(thrown)
                    .as("local-consumer seharusnya bisa start pada mode langsung tanpa konfigurasi JNDI")
                    .isNull();

            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            ObjectMapper json = context.getBean(ObjectMapper.class);

            String id = "local-direct-" + UUID.randomUUID();
            DockShipPayload payload = new DockShipPayload(
                    id, 1, 10, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.00"),
                    new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", "A", null, T0, T0.minusHours(1),
                    null, null, null, T0, "PKK-DIRECT", null, null, null, Boolean.FALSE, Boolean.FALSE);
            DockShipEvent event = new DockShipEvent(
                    UUID.randomUUID().toString(),
                    DockShipEvent.CURRENT_SCHEMA_VERSION,
                    DockShipEventType.UPSERT,
                    payload.id(),
                    T0.plusSeconds(1),
                    payload.updatedAt(),
                    payload);

            String serialized = json.writeValueAsString(event);
            try (ActiveMQConnectionFactory cf = new ActiveMQConnectionFactory(brokerUrl())) {
                JmsTemplate sender = new JmsTemplate(cf);
                sender.convertAndSend(QUEUE, serialized);
            }

            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                List<String> statuses = jdbc.queryForList(
                        "SELECT status FROM integration_inbox WHERE event_id=?", String.class, event.eventId());
                assertThat(statuses).containsExactly("SUCCESS");
            });
        } finally {
            if (context != null) {
                context.close();
            }
        }
    }
}
