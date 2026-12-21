package com.asdp.ferizy.dockshipsync.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Membuktikan nilai kolom bertipe khusus DDL dev (date, timestamp, double) tidak berubah saat consumer
 * menulis event ke dock_ship. Situs test: branch 1, harbor 10.
 */
@Testcontainers
@SpringBootTest
class DevSchemaApplyIntegrationTest {
    static final String QUEUE = "FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010";

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0").withDatabaseName("Core_ticketing")
            .withEnv("TZ", "Asia/Jakarta");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", mysql::getJdbcUrl);
        r.add("spring.datasource.username", mysql::getUsername);
        r.add("spring.datasource.password", mysql::getPassword);
        r.add("spring.sql.init.mode", () -> "always");
        r.add("spring.sql.init.schema-locations", () -> "classpath:test-dock-ship-schema.sql,"
                + "classpath:db/migration/V1__create_integration_inbox.sql,"
                + "classpath:db/migration/V2__add_sync_state_and_inbox_error.sql");
        r.add("site.branch-id", () -> "1");
        r.add("site.harbor-id", () -> "10");
        r.add("sync.error-queue", () -> "FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616));
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired JmsTemplate jms;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test
    void appliedRowKeepsDevColumnValues() throws Exception {
        String id = "dev-" + UUID.randomUUID();
        LocalDateTime updatedAt = LocalDateTime.of(2026, 12, 17, 10, 29, 58);
        DockShipPayload data = new DockShipPayload(id, 1, 10, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.5"),
                new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", "A", LocalDateTime.of(2026, 12, 17, 0, 0),
                LocalDateTime.of(2026, 12, 17, 8, 0), LocalDateTime.of(2026, 12, 17, 7, 0), null, null, null, updatedAt,
                "PKK-1", null, null, null, Boolean.TRUE, Boolean.FALSE);
        DockShipEvent event = new DockShipEvent(UUID.randomUUID().toString(), DockShipEvent.CURRENT_SCHEMA_VERSION,
                DockShipEventType.UPSERT, id, updatedAt.plusSeconds(1), updatedAt, data);

        jms.convertAndSend(QUEUE, json.writeValueAsString(event));

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            List<String> s = jdbc.queryForList("SELECT status FROM integration_inbox WHERE event_id=?", String.class, event.eventId());
            assertThat(s).containsExactly("SUCCESS");
        });

        Map<String, Object> r = jdbc.queryForMap("SELECT DATE_FORMAT(created_at,'%Y-%m-%d %H:%i:%s') AS created_at, "
                + "DATE_FORMAT(dock_time,'%Y-%m-%d %H:%i:%s') AS dock_time, gs_rekap, dock_price FROM dock_ship WHERE id=?", id);
        assertThat(r.get("created_at")).isEqualTo("2026-12-17 07:00:00");
        assertThat(r.get("dock_time")).isEqualTo("2026-12-17 08:00:00");
        assertThat(String.valueOf(r.get("gs_rekap"))).isEqualTo("2026-12-17");
        assertThat(new BigDecimal(String.valueOf(r.get("dock_price")))).isEqualByComparingTo("1250000.5");
    }
}
