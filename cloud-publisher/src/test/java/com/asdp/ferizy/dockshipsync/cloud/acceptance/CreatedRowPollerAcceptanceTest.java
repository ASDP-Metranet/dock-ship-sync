package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.DockShipChangePoller;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Tes penerimaan PLAN-2 K1: jalur dock_ship_created untuk baris dock_ship dengan updated_at NULL.
 */
@SpringBootTest(classes = com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication.class)
class CreatedRowPollerAcceptanceTest {
    static final String MAIN = "dock_ship";
    static final String CREATED = "dock_ship_created";
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_CREATED_ROW");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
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
        jdbc.update("DELETE FROM integration_poll_error");
        jdbc.update("DELETE FROM integration_poll_checkpoint");
        setCheckpoint(MAIN);
        setCheckpoint(CREATED);
    }

    void setCheckpoint(String name) {
        jdbc.update("INSERT INTO integration_poll_checkpoint(poller_name,last_updated_at,last_id,updated_at) "
                + "VALUES(?,TIMESTAMP '2020-01-01 00:00:00',' '," + OracleTestDatabase.NOW_WIB + ")", name);
    }

    /** createdAtSql dan updatedAtSql berupa ekspresi SQL (literal atau fungsi). */
    void insertDockShip(String id, Integer branchId, String createdAtSql, String updatedAtSql) {
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,"
                + "gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip) "
                + "VALUES (?,?,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',TIMESTAMP '2020-01-01 08:00:00',"
                + createdAtSql + "," + updatedAtSql + ",'PKK-1',1,0)", id, branchId);
    }

    List<String> outboxIds() {
        return jdbc.queryForList("SELECT aggregate_id FROM integration_outbox ORDER BY aggregate_id", String.class);
    }

    Map<String, Object> checkpoint(String name) {
        return jdbc.queryForMap("SELECT TO_CHAR(last_updated_at,'YYYY-MM-DD HH24:MI:SS') AS last_updated_at, last_id "
                + "FROM integration_poll_checkpoint WHERE poller_name = ?", name);
    }

    @Test
    void enqueuesNewRowWithNullUpdatedAt() {
        insertDockShip("baru", 1, "TIMESTAMP '2020-01-02 10:00:00'", "NULL");

        assertThat(poller.pollOnce()).isEqualTo(1);

        assertThat(outboxIds()).containsExactly("baru");
        assertThat(checkpoint(CREATED).get("last_updated_at")).isEqualTo("2020-01-02 10:00:00");
        assertThat(checkpoint(CREATED).get("last_id")).isEqualTo("baru");
    }

    @Test
    void doesNotReenqueueCreatedRow() {
        insertDockShip("baru", 1, "TIMESTAMP '2020-01-02 10:00:00'", "NULL");

        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(poller.pollOnce()).isEqualTo(0);
    }

    @Test
    void updatedRowIsEnqueuedByMainStream() {
        insertDockShip("baru", 1, "TIMESTAMP '2020-01-02 10:00:00'", "NULL");
        assertThat(poller.pollOnce()).isEqualTo(1);

        jdbc.update("UPDATE dock_ship SET updated_at=TIMESTAMP '2020-01-03 00:00:00' WHERE id=?", "baru");

        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='baru'", Integer.class)).isEqualTo(2);
    }

    @Test
    void rowWithUpdatedAtIsEnqueuedOnlyOnce() {
        insertDockShip("lengkap", 1, "TIMESTAMP '2020-01-02 10:00:00'", "TIMESTAMP '2020-01-02 10:00:00'");

        assertThat(poller.pollOnce()).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id='lengkap'", Integer.class)).isEqualTo(1);
    }

    @Test
    void createdStreamRespectsLag() {
        insertDockShip("masaDepan", 1, OracleTestDatabase.NOW_WIB + " + NUMTODSINTERVAL(3600, 'SECOND')", "NULL");

        assertThat(poller.pollOnce()).isEqualTo(0);

        assertThat(checkpoint(CREATED).get("last_updated_at")).isEqualTo("2020-01-01 00:00:00");
        assertThat(checkpoint(CREATED).get("last_id")).isEqualTo(" ");
    }

    @Test
    void createdStreamSkipsRowsWithoutRouting() {
        insertDockShip("tanpaRute", null, "TIMESTAMP '2020-01-02 10:00:00'", "NULL");
        insertDockShip("lengkap", 1, "TIMESTAMP '2020-01-03 10:00:00'", "NULL");

        assertThat(poller.pollOnce()).isEqualTo(1);

        assertThat(outboxIds()).containsExactly("lengkap");
        assertThat(checkpoint(CREATED).get("last_id")).isEqualTo("lengkap");
    }

    @Test
    void initializesCreatedCheckpointWhenMissing() {
        jdbc.update("DELETE FROM integration_poll_checkpoint");
        insertDockShip("lama", 1, "TIMESTAMP '2020-01-02 10:00:00'", "NULL");

        assertThat(poller.pollOnce()).isEqualTo(0);

        assertThat(jdbc.queryForList("SELECT poller_name FROM integration_poll_checkpoint", String.class))
                .containsExactlyInAnyOrder(MAIN, CREATED);
    }
}
