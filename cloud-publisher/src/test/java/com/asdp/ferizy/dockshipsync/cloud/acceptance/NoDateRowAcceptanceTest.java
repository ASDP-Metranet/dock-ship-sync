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

/** Tes penerimaan PLAN-6 K4/§4.5: baris tanpa updated_at dan created_at dicatat sekali di integration_poll_error. */
@SpringBootTest(classes = CloudPublisherApplication.class)
class NoDateRowAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_NO_DATE");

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

    @Test
    void barisTanpaTanggalDicatatSekali() {
        String idD = "no-date-" + UUID.randomUUID();
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                + "approve_manifest,tootlip) VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',"
                + "TIMESTAMP '2026-12-26 08:00:00',NULL,NULL,'PKK-ND',1,0)", idD);

        poller.pollOnce();
        poller.pollOnce();

        Integer errCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_poll_error WHERE poller_name = 'dock_ship_no_date' AND dock_ship_id = ?",
                Integer.class, idD);
        assertThat(errCount).isEqualTo(1);

        Integer outboxCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, idD);
        assertThat(outboxCount).isEqualTo(0);
    }
}
