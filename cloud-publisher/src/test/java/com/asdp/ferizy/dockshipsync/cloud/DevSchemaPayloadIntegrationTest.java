package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Membuktikan nilai kolom bertipe khusus DDL Oracle (NUMBER, TIMESTAMP, CLOB) tidak berubah
 * saat dibaca publisher menjadi payload outbox. Baris diisi dengan literal SQL, bukan lewat kode aplikasi.
 */
@Testcontainers
@SpringBootTest
class DevSchemaPayloadIntegrationTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_DEV_PAYLOAD");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("sync.publisher-delay-ms", () -> "3600000");
        r.add("sync.stuck-check-delay-ms", () -> "3600000");
        r.add("sync.poller.enabled", () -> "false");
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616));
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipOutboxService outbox;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test
    void payloadKeepsDevColumnValues() throws Exception {
        String id = "dev-" + UUID.randomUUID();
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,"
                + "bea_kepil,gs_shift,gs_regu,gs_rekap,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip) VALUES "
                + "('" + id + "',1,123,1001,25,4,1250000.5,850.50,1,425000.00,0,'1','A',TIMESTAMP '2026-12-17 00:00:00',"
                + "TIMESTAMP '2026-12-17 08:00:00',TIMESTAMP '2026-12-17 07:00:00',TIMESTAMP '2026-12-17 10:29:58','PKK-1',1,0)");

        String eventId = outbox.enqueueCurrentState(id, DockShipEventType.UPSERT);

        Map<String, Object> row = jdbc.queryForMap("SELECT destination_queue FROM integration_outbox WHERE event_id=?", eventId);
        String payloadJson = jdbc.queryForObject("SELECT payload FROM integration_outbox WHERE event_id=?", String.class, eventId);
        DockShipEvent event = json.readValue(payloadJson, DockShipEvent.class);

        assertThat(event.data().branchId()).isEqualTo(1);
        assertThat(event.data().harborId()).isEqualTo(123);
        assertThat(event.data().routeId()).isEqualTo(java.math.BigInteger.valueOf(1001));
        assertThat(event.data().dockPrice()).isEqualByComparingTo("1250000.5");
        assertThat(event.data().gsRekap()).isEqualTo(LocalDateTime.of(2026, 12, 17, 0, 0));
        assertThat(event.data().dockTime()).isEqualTo(LocalDateTime.of(2026, 12, 17, 8, 0));
        assertThat(event.data().createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 17, 7, 0));
        assertThat(event.sourceUpdatedAt()).isEqualTo(LocalDateTime.of(2026, 12, 17, 10, 29, 58));
        assertThat(row.get("destination_queue")).isEqualTo("FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.123");
    }
}
