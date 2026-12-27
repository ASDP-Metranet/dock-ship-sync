package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.DockShipChangePoller;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-6 K1/K2/§4.5: baca ulang menangkap baris yang commit terlambat di belakang checkpoint. */
@SpringBootTest(classes = CloudPublisherApplication.class)
class LateCommitRescanAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_LATE_RESCAN");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("sync.poller.lag-seconds", () -> "0");
        r.add("sync.poller.rescan-seconds", () -> "300");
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
    }

    private void insertRow(String id, String createdAtSql, String updatedAtSql) {
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                + "approve_manifest,tootlip) VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',"
                + "TIMESTAMP '2026-12-26 08:00:00'," + createdAtSql + "," + updatedAtSql + ",'PKK-LC',1,0)", id);
    }

    @Test
    void barisUpdateYangCommitTerlambatTetapTerkirim() throws InterruptedException {
        poller.pollOnce();
        Thread.sleep(1_100L);

        String idA = "late-a-" + UUID.randomUUID();
        insertRow(idA, OracleTestDatabase.NOW_WIB, OracleTestDatabase.NOW_WIB);
        poller.pollOnce();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idA))
                .isEqualTo(1);

        String idB = "late-b-" + UUID.randomUUID();
        String bTimeSql = OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(30, 'SECOND')";
        insertRow(idB, bTimeSql, bTimeSql);
        Timestamp expectedB = jdbc.queryForObject(
                "SELECT updated_at FROM dock_ship WHERE id = ?", Timestamp.class, idB);

        poller.pollOnce();

        List<Timestamp> outboxB = jdbc.queryForList(
                "SELECT source_changed_at FROM integration_outbox WHERE aggregate_id = ?", Timestamp.class, idB);
        assertThat(outboxB).containsExactly(expectedB);

        poller.pollOnce();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idA))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idB))
                .isEqualTo(1);
    }

    @Test
    void barisBaruYangCommitTerlambatTetapTerkirim() throws InterruptedException {
        poller.pollOnce();
        Thread.sleep(1_100L);

        String idAwal = "late-c-awal-" + UUID.randomUUID();
        insertRow(idAwal, OracleTestDatabase.NOW_WIB, "NULL");
        poller.pollOnce();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idAwal))
                .isEqualTo(1);

        String idC = "late-c-" + UUID.randomUUID();
        insertRow(idC, OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(30, 'SECOND')", "NULL");
        Timestamp expectedC = jdbc.queryForObject(
                "SELECT created_at FROM dock_ship WHERE id = ?", Timestamp.class, idC);

        poller.pollOnce();

        List<Timestamp> outboxC = jdbc.queryForList(
                "SELECT source_changed_at FROM integration_outbox WHERE aggregate_id = ?", Timestamp.class, idC);
        assertThat(outboxC).containsExactly(expectedC);

        poller.pollOnce();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idC))
                .isEqualTo(1);
    }
}
