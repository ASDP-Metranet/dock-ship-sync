package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
class DockShipChangePollerIntegrationTest {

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
        r.add("sync.poller.lag-seconds", () -> "0");
        r.add("sync.poller.batch-size", () -> "2");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://localhost:1");
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipChangePoller poller;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void resetState() {
        jdbc.update("DELETE FROM dock_ship");
        jdbc.update("DELETE FROM integration_outbox");
        jdbc.update("REPLACE INTO integration_poll_checkpoint(poller_name,last_updated_at,last_id,updated_at) VALUES('dock_ship','2020-01-01 00:00:00','',NOW())");
    }

    void insertDockShip(String id, Integer branchId, Integer harborId, String updatedAtSql) {
        jdbc.update("""
                INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
                  gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip)
                VALUES (?,?,?,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A','2026-12-08 08:00:00','2026-12-08 07:00:00',""" + updatedAtSql + ",'PKK-1',1,0)",
                id, branchId, harborId);
    }

    List<String> outboxAggregateIds() {
        return jdbc.queryForList("SELECT aggregate_id FROM integration_outbox", String.class);
    }

    Map<String, Object> checkpoint() {
        return jdbc.queryForMap("SELECT * FROM integration_poll_checkpoint WHERE poller_name = ?", DockShipChangePoller.POLLER_NAME);
    }

    static LocalDateTime toLocalDateTime(Object value) {
        if (value instanceof LocalDateTime ldt) {
            return ldt;
        }
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        throw new AssertionError("Tipe waktu tidak dikenal: " + value);
    }

    @Test
    void enqueuesRowsChangedAfterCheckpointOrderedByUpdatedAtThenId() {
        insertDockShip("a", 1, 10, "'2020-01-02 10:00:00'");
        insertDockShip("b", 1, 10, "'2020-01-02 10:00:00'");
        insertDockShip("old", 1, 10, "'2019-12-31 00:00:00'");

        assertThat(poller.pollOnce()).isEqualTo(2);
        assertThat(outboxAggregateIds()).containsExactlyInAnyOrder("a", "b");
        assertThat(toLocalDateTime(checkpoint().get("last_updated_at"))).isEqualTo(LocalDateTime.of(2020, 1, 2, 10, 0));
        assertThat(checkpoint().get("last_id")).isEqualTo("b");
    }

    @Test
    void doesNotReenqueueUnchangedRows() {
        insertDockShip("r1", 1, 10, "'2020-01-02 10:00:00'");

        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(poller.pollOnce()).isEqualTo(0);
    }

    @Test
    void reenqueuesRowWhenUpdatedAtAdvances() {
        insertDockShip("r1", 1, 10, "'2020-01-02 10:00:00'");
        assertThat(poller.pollOnce()).isEqualTo(1);

        jdbc.update("UPDATE dock_ship SET updated_at = '2020-01-03 00:00:00' WHERE id = 'r1'");
        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = 'r1'", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void batchSizeLimitsRowsPerPollAndNextPollContinues() {
        insertDockShip("r1", 1, 10, "'2020-01-02 10:00:00'");
        insertDockShip("r2", 1, 10, "'2020-01-02 11:00:00'");
        insertDockShip("r3", 1, 10, "'2020-01-02 12:00:00'");

        assertThat(poller.pollOnce()).isEqualTo(2);
        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(outboxAggregateIds()).containsExactlyInAnyOrder("r1", "r2", "r3");
    }

    @Test
    void defersRowsNewerThanLagCutoff() {
        insertDockShip("future", 1, 10, "DATE_ADD(NOW(), INTERVAL 1 HOUR)");

        assertThat(poller.pollOnce()).isEqualTo(0);
        assertThat(outboxAggregateIds()).isEmpty();
        assertThat(toLocalDateTime(checkpoint().get("last_updated_at"))).isEqualTo(LocalDateTime.of(2020, 1, 1, 0, 0));
        assertThat(checkpoint().get("last_id")).isEqualTo("");
    }

    @Test
    void skipsRowsWithoutRoutingAndAdvancesCheckpoint() {
        insertDockShip("noroute", null, 10, "'2020-01-02 10:00:00'");
        insertDockShip("ok", 1, 10, "'2020-01-03 10:00:00'");

        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(outboxAggregateIds()).containsExactly("ok");
        assertThat(checkpoint().get("last_id")).isEqualTo("ok");
    }

    @Test
    void concurrentPollsDoNotDuplicateEvents() throws Exception {
        insertDockShip("c1", 1, 10, "'2020-01-02 10:00:00'");
        insertDockShip("c2", 1, 10, "'2020-01-02 10:01:00'");
        insertDockShip("c3", 1, 10, "'2020-01-02 10:02:00'");
        insertDockShip("c4", 1, 10, "'2020-01-02 10:03:00'");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> worker = () -> {
                int sum = 0;
                int n;
                while ((n = poller.pollOnce()) > 0) {
                    sum += n;
                }
                return sum;
            };
            Future<Integer> f1 = pool.submit(worker);
            Future<Integer> f2 = pool.submit(worker);
            int total = f1.get() + f2.get();
            assertThat(total).isEqualTo(4);
        } finally {
            pool.shutdownNow();
        }

        List<String> ids = outboxAggregateIds();
        assertThat(ids).hasSize(4).containsExactlyInAnyOrder("c1", "c2", "c3", "c4");
    }

    @Test
    void initializesCheckpointWhenMissing() {
        jdbc.update("DELETE FROM integration_poll_checkpoint");
        insertDockShip("old", 1, 10, "'2020-01-02 10:00:00'");

        assertThat(poller.pollOnce()).isEqualTo(0);
        assertThat(checkpoint().get("poller_name")).isEqualTo(DockShipChangePoller.POLLER_NAME);
    }
}
