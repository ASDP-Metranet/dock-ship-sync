package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.DockShipChangePoller;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-4 K1/K3/§4.4: cabang 4 digit (1011/348) masuk outbox dengan nama queue benar. */
@SpringBootTest(classes = CloudPublisherApplication.class)
class BranchFourDigitAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_BRANCH_4D");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("sync.poller.lag-seconds", () -> "0");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://localhost:1");
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipChangePoller poller;
    @Autowired JdbcTemplate jdbc;

    private record OutboxRow(int branchId, int harborId, String destinationQueue, String payload) {}

    @Test
    void cabangEmpatDigitMasukOutboxDenganQueueBenar() throws InterruptedException {
        poller.pollOnce();
        Thread.sleep(1_100L);

        String id = "branch-4d-" + UUID.randomUUID();
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                + "approve_manifest,tootlip) VALUES (?,1011,348,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',"
                + "TIMESTAMP '2026-12-23 08:00:00'," + OracleTestDatabase.NOW_WIB + "," + OracleTestDatabase.NOW_WIB
                + ",'PKK-4D',1,0)", id);

        poller.pollOnce();

        List<OutboxRow> rows = jdbc.query(
                "SELECT branch_id, harbor_id, destination_queue, payload FROM integration_outbox WHERE aggregate_id = ?",
                (rs, i) -> new OutboxRow(
                        rs.getInt("branch_id"),
                        rs.getInt("harbor_id"),
                        rs.getString("destination_queue"),
                        rs.getString("payload")),
                id);

        assertThat(rows).hasSize(1);
        OutboxRow row = rows.get(0);
        assertThat(row.branchId()).isEqualTo(1011);
        assertThat(row.harborId()).isEqualTo(348);
        assertThat(row.destinationQueue()).isEqualTo("FERIZY.DOCK_SHIP.BRANCH.1011.HARBOR.348");
        assertThat(row.payload()).contains("\"branch_id\":1011");
    }
}
