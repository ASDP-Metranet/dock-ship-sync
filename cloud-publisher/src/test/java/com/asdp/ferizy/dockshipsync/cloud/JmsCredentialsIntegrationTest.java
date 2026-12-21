package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest
class JmsCredentialsIntegrationTest {

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mariadb:10.4").asCompatibleSubstituteFor("mysql"))
            .withDatabaseName("Core_ticketing")
            .withEnv("TZ", "Asia/Jakarta");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "false")
            .withEnv("ARTEMIS_USER", "dss")
            .withEnv("ARTEMIS_PASSWORD", "dss-secret")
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
                + "classpath:db/migration/V2__add_outbox_processing_started_at.sql,"
                + "classpath:db/migration/V3__create_integration_poll_checkpoint.sql,"
                + "classpath:db/migration/V4__add_dock_ship_updated_at_index.sql");
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("sync.poller.enabled", () -> "false");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616));
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
        r.add("jms.username", () -> "dss");
        r.add("jms.password", () -> "dss-secret");
    }

    @Autowired DockShipOutboxService outbox;
    @Autowired OutboxPublisher publisher;
    @Autowired JdbcTemplate jdbc;

    @Test
    void publishesWithEmsCredentials() {
        String id = "cred-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
                  gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip)
                VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A','2026-12-08 08:00:00','2026-12-08 07:00:00','2026-12-08 10:29:58','PKK-1',1,0)
                """, id);

        String eventId = outbox.enqueueCurrentState(id, DockShipEventType.UPSERT);
        publisher.publishBatch();

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM integration_outbox WHERE event_id = ?", eventId);
        assertThat(row.get("status")).isEqualTo("PUBLISHED");
    }
}
