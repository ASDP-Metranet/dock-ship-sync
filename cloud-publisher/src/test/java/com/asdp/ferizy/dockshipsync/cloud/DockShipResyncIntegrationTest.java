package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest
class DockShipResyncIntegrationTest {

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mariadb:10.4").asCompatibleSubstituteFor("mysql"))
            .withDatabaseName("Core_ticketing")
            .withEnv("TZ", "Asia/Jakarta");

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
        r.add("sync.resync.batch-size", () -> "2");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://localhost:1");
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipResyncService service;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void resetState() {
        jdbc.update("DELETE FROM dock_ship");
        jdbc.update("DELETE FROM integration_outbox");
    }

    void insertDockShip(String id, Integer branchId, Integer harborId, String updatedAtSql) {
        jdbc.update("""
                INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
                  gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip)
                VALUES (?,?,?,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A','2026-12-08 08:00:00','2026-12-08 07:00:00',""" + updatedAtSql + ",'PKK-1',1,0)",
                id, branchId, harborId);
    }

    @Test
    void resyncsAllRowsOfOneHarborAcrossBatches() {
        insertDockShip("h10-a", 1, 10, "'2020-01-01 00:00:00'");
        insertDockShip("h10-b", 1, 10, "NULL");
        insertDockShip("h10-c", 1, 10, "'2020-01-02 00:00:00'");
        insertDockShip("h11-a", 1, 11, "'2020-01-01 00:00:00'");

        assertThat(service.resync(new ResyncRequest(null, 1, 10, null))).isEqualTo(3);
        assertThat(jdbc.queryForList("SELECT DISTINCT destination_queue FROM integration_outbox", String.class))
                .containsExactly("FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010");
        assertThat(jdbc.queryForList("SELECT aggregate_id FROM integration_outbox", String.class))
                .containsExactlyInAnyOrder("h10-a", "h10-b", "h10-c");
    }

    @Test
    void updatedSinceFiltersOlderRows() {
        insertDockShip("old-row", 1, 10, "'2020-01-01 00:00:00'");
        insertDockShip("new-row", 1, 10, "'2020-02-01 00:00:00'");

        assertThat(service.resync(new ResyncRequest(null, 1, 10, LocalDateTime.of(2020, 1, 15, 0, 0)))).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT aggregate_id FROM integration_outbox", String.class))
                .containsExactly("new-row");
    }

    @Test
    void singleIdResyncEnqueuesOneEvent() {
        insertDockShip("single-1", 1, 10, "'2020-01-01 00:00:00'");

        assertThat(service.resync(new ResyncRequest("single-1", null, null, null))).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT aggregate_id FROM integration_outbox", String.class))
                .containsExactly("single-1");
    }

    @Test
    void unknownHarborEnqueuesNothing() {
        assertThat(service.resync(new ResyncRequest(null, 9, 99, null))).isEqualTo(0);
        assertThat(jdbc.queryForList("SELECT aggregate_id FROM integration_outbox", String.class)).isEmpty();
    }

    @Test
    void singleIdResyncOfMissingRowFails() {
        assertThatThrownBy(() -> service.resync(new ResyncRequest("tidak-ada", null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
