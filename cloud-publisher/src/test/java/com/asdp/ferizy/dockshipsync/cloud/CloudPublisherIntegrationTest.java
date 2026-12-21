package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.jms.TextMessage;
import java.time.Duration;
import java.time.LocalDateTime;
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
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Menjalankan cloud-publisher sungguhan terhadap MySQL dan ActiveMQ Artemis (Jakarta JMS lewat JNDI,
 * pengganti TIBCO EMS). Scheduler dibuat sangat jarang agar test memanggil publishBatch/requeueStuck sendiri.
 */
@Testcontainers
@SpringBootTest
class CloudPublisherIntegrationTest {
    static final String QUEUE = "FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010";

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mariadb:10.4").asCompatibleSubstituteFor("mysql"))
            .withDatabaseName("Core_ticketing")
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
                + "classpath:db/migration/V1__create_integration_outbox.sql,"
                + "classpath:db/migration/V2__add_outbox_processing_started_at.sql");
        r.add("sync.publisher-delay-ms", () -> "3600000");
        r.add("sync.stuck-check-delay-ms", () -> "3600000");
        r.add("sync.processing-timeout-seconds", () -> "60");
        r.add("sync.poller.enabled", () -> "false");
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616));
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipOutboxService outbox;
    @Autowired OutboxPublisher publisher;
    @Autowired JdbcTemplate jdbc;
    @Autowired JmsTemplate jms;
    @Autowired ObjectMapper json;

    void insertDockShip(String id, Integer approveManifest) {
        jdbc.update("""
                INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
                  gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip)
                VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A','2026-12-08 08:00:00','2026-12-08 07:00:00','2026-12-08 10:29:58','PKK-1',?,0)
                """, id, approveManifest);
    }

    Map<String, Object> outboxRow(String eventId) {
        return jdbc.queryForMap("SELECT * FROM integration_outbox WHERE event_id=?", eventId);
    }

    @Test
    void enqueueAndPublishDeliversFullEventToHarborQueue() throws Exception {
        String id = "it-" + UUID.randomUUID();
        insertDockShip(id, 1);

        String eventId = outbox.enqueueCurrentState(id, DockShipEventType.UPSERT);
        Map<String, Object> pending = outboxRow(eventId);
        assertThat(pending.get("status")).isEqualTo("PENDING");
        assertThat(pending.get("destination_queue")).isEqualTo(QUEUE);

        publisher.publishBatch();

        Map<String, Object> published = outboxRow(eventId);
        assertThat(published.get("status")).isEqualTo("PUBLISHED");
        assertThat(published.get("processing_started_at")).isNull();

        jms.setReceiveTimeout(10_000);
        TextMessage msg = (TextMessage) jms.receiveSelected(QUEUE, "event_id = '" + eventId + "'");
        assertThat(msg).isNotNull();
        DockShipEvent event = json.readValue(msg.getText(), DockShipEvent.class);
        assertThat(event.eventId()).isEqualTo(eventId);
        assertThat(event.sourceUpdatedAt()).isEqualTo(LocalDateTime.of(2026, 12, 8, 10, 29, 58));
        assertThat(event.data().id()).isEqualTo(id);
        assertThat(event.data().harborId()).isEqualTo(10);        // INT UNSIGNED -> Long -> Integer
        assertThat(event.data().approveManifest()).isTrue();       // TINYINT(1) -> Boolean
        assertThat(event.data().tootlip()).isFalse();
        assertThat(event.data().idPkk()).isEqualTo("PKK-1");
        assertThat(event.data().dockPrice()).isEqualByComparingTo("1250000.00");
    }

    @Test
    void stuckProcessingRowIsRequeued() {
        String eventId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at,processing_started_at)
                VALUES (?,'stuck',1,10,?,'{}','PROCESSING',NOW(),NOW(),DATE_SUB(NOW(), INTERVAL 1 HOUR))
                """, eventId, QUEUE);
        String freshId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at,processing_started_at)
                VALUES (?,'fresh',1,10,?,'{}','PROCESSING',NOW(),NOW(),NOW())
                """, freshId, QUEUE);

        publisher.requeueStuck();

        assertThat(outboxRow(eventId).get("status")).isEqualTo("RETRY");
        assertThat(outboxRow(freshId).get("status")).isEqualTo("PROCESSING");
    }

    @Test
    void publishFailureMovesRowToRetryWithBackoff() {
        String eventId = UUID.randomUUID().toString();
        // Nama queue tidak valid untuk Artemis tidak mudah dibuat; gunakan destination kosong agar convertAndSend gagal.
        jdbc.update("""
                INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at)
                VALUES (?,'fail',1,10,'','{}','PENDING',DATE_SUB(NOW(), INTERVAL 1 DAY),NOW())
                """, eventId);

        publisher.publishBatch();

        Map<String, Object> row = outboxRow(eventId);
        assertThat(row.get("status")).isEqualTo("RETRY");
        assertThat(row.get("retry_count")).isEqualTo(1);
        assertThat(row.get("last_error")).isNotNull();
        assertThat(row.get("processing_started_at")).isNull();
    }
}
