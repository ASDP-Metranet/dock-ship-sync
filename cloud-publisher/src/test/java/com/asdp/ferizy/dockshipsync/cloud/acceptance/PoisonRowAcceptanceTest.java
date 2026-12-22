package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * Tes penerimaan PLAN-2 K2: baris rusak (ship_id di luar rentang Integer) dicatat dan dilewati,
 * sedangkan kegagalan infrastruktur me-rollback batch.
 */
@SpringBootTest(classes = com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication.class)
class PoisonRowAcceptanceTest {
    static final String MAIN = "dock_ship";
    static final String CREATED = "dock_ship_created";
    /** Muat di NUMBER(10), tetapi melebihi Integer.MAX_VALUE. */
    static final long SHIP_ID_DI_LUAR_RENTANG = 4_000_000_000L;
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_POISON_ROW");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("sync.poller.lag-seconds", () -> "0");
        r.add("sync.poller.batch-size", () -> "10");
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

    void insertDockShip(String id, long shipId, String createdAtSql, String updatedAtSql) {
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,"
                + "gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip) "
                + "VALUES (?,1,10,1001,?,4,1250000.00,850.50,1,425000.00,0,'1','A',TIMESTAMP '2020-01-01 08:00:00',"
                + createdAtSql + "," + updatedAtSql + ",'PKK-1',1,0)", id, shipId);
    }

    /** Tiga baris berurutan pada jalur dock_ship (updated_at terisi). */
    void insertOnMainStream() {
        insertDockShip("ok1", 25, "TIMESTAMP '2020-01-01 07:00:00'", "TIMESTAMP '2020-01-02 10:00:00'");
        insertDockShip("rusak", SHIP_ID_DI_LUAR_RENTANG, "TIMESTAMP '2020-01-01 07:00:00'", "TIMESTAMP '2020-01-02 10:01:00'");
        insertDockShip("ok2", 25, "TIMESTAMP '2020-01-01 07:00:00'", "TIMESTAMP '2020-01-02 10:02:00'");
    }

    /** Tiga baris berurutan pada jalur dock_ship_created (updated_at NULL). */
    void insertOnCreatedStream() {
        insertDockShip("ok1", 25, "TIMESTAMP '2020-01-02 10:00:00'", "NULL");
        insertDockShip("rusak", SHIP_ID_DI_LUAR_RENTANG, "TIMESTAMP '2020-01-02 10:01:00'", "NULL");
        insertDockShip("ok2", 25, "TIMESTAMP '2020-01-02 10:02:00'", "NULL");
    }

    /** pollOnce() tidak boleh melempar pada baris rusak; bila melempar, hasilnya kegagalan assertion, bukan error. */
    int pollOnceWithoutThrowing() {
        try {
            return poller.pollOnce();
        } catch (RuntimeException e) {
            throw new AssertionError("pollOnce() seharusnya melewati baris rusak, tetapi melempar: " + e, e);
        }
    }

    List<String> outboxIds() {
        return jdbc.queryForList("SELECT aggregate_id FROM integration_outbox ORDER BY aggregate_id", String.class);
    }

    String checkpointLastId(String name) {
        return jdbc.queryForObject("SELECT last_id FROM integration_poll_checkpoint WHERE poller_name = ?", String.class, name);
    }

    void assertSinglePollError(String pollerName, String sourceChangedAt) {
        List<Map<String, Object>> errors = jdbc.queryForList("SELECT poller_name, dock_ship_id, "
                + "TO_CHAR(source_changed_at,'YYYY-MM-DD HH24:MI:SS') AS source_changed_at, error_message FROM integration_poll_error");
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0).get("poller_name")).isEqualTo(pollerName);
        assertThat(errors.get(0).get("dock_ship_id")).isEqualTo("rusak");
        assertThat(errors.get(0).get("source_changed_at")).isEqualTo(sourceChangedAt);
        assertThat((String) errors.get(0).get("error_message")).contains("melebihi rentang Integer");
    }

    @Test
    void poisonRowIsRecordedAndSkipped() {
        insertOnMainStream();

        assertThat(pollOnceWithoutThrowing()).isEqualTo(2);

        assertThat(outboxIds()).containsExactly("ok1", "ok2");
        assertSinglePollError(MAIN, "2020-01-02 10:01:00");
        assertThat(checkpointLastId(MAIN)).isEqualTo("ok2");
    }

    @Test
    void poisonRowInCreatedStreamIsRecordedAndSkipped() {
        insertOnCreatedStream();

        assertThat(pollOnceWithoutThrowing()).isEqualTo(2);

        assertThat(outboxIds()).containsExactly("ok1", "ok2");
        assertSinglePollError(CREATED, "2020-01-02 10:01:00");
        assertThat(checkpointLastId(CREATED)).isEqualTo("ok2");
    }

    @Test
    void poisonRowIsNotRetriedForever() {
        insertOnMainStream();
        assertThat(pollOnceWithoutThrowing()).isEqualTo(2);

        assertThat(pollOnceWithoutThrowing()).isEqualTo(0);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_poll_error", Integer.class)).isEqualTo(1);
    }

    @Test
    void infrastructureFailureRollsBackBatch() {
        insertDockShip("ok1", 25, "TIMESTAMP '2020-01-01 07:00:00'", "TIMESTAMP '2020-01-02 10:00:00'");
        jdbc.execute("ALTER TABLE integration_outbox RENAME TO integration_outbox_x");
        try {
            assertThatThrownBy(() -> poller.pollOnce()).isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.execute("ALTER TABLE integration_outbox_x RENAME TO integration_outbox");
        }

        assertThat(checkpointLastId(MAIN)).isEqualTo(" ");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_poll_error", Integer.class)).isEqualTo(0);
    }
}
