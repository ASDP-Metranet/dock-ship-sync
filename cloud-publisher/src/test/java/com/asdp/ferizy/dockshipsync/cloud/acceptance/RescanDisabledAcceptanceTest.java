package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.DockShipChangePoller;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-6 K1/§4.5: rescan-seconds=0 mematikan baca ulang di belakang checkpoint. */
@SpringBootTest(classes = CloudPublisherApplication.class)
class RescanDisabledAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_RESCAN_OFF");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("sync.poller.lag-seconds", () -> "0");
        r.add("sync.poller.rescan-seconds", () -> "0");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://localhost:1");
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipChangePoller poller;
    @Autowired JdbcTemplate jdbc;

    @Test
    void bacaUlangMatiBarisTerlambatTidakDiambil() throws InterruptedException {
        poller.pollOnce();
        Thread.sleep(1_100L);

        String idA = "rescan-off-a-" + UUID.randomUUID();
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                + "approve_manifest,tootlip) VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',"
                + "TIMESTAMP '2026-12-26 08:00:00'," + OracleTestDatabase.NOW_WIB + "," + OracleTestDatabase.NOW_WIB
                + ",'PKK-OFF',1,0)", idA);
        poller.pollOnce();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idA))
                .isEqualTo(1);

        String idB = "rescan-off-b-" + UUID.randomUUID();
        String bTimeSql = OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(30, 'SECOND')";
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                + "approve_manifest,tootlip) VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',"
                + "TIMESTAMP '2026-12-26 08:00:00'," + bTimeSql + "," + bTimeSql + ",'PKK-OFF',1,0)", idB);
        poller.pollOnce();

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idB))
                .isEqualTo(0);
    }
}
