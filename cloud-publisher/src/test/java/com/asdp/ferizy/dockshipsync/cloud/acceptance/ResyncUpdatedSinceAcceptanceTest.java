package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.DockShipResyncService;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import com.asdp.ferizy.dockshipsync.cloud.ResyncRequest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-6 K3/§4.5: resync updated-since memakai COALESCE(updated_at, created_at) >= ?. */
@SpringBootTest(classes = CloudPublisherApplication.class)
class ResyncUpdatedSinceAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_RESYNC_SINCE");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("sync.poller.lag-seconds", () -> "0");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://localhost:1");
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipResyncService resyncService;
    @Autowired JdbcTemplate jdbc;

    private void insertRow(String id, String createdAtSql, String updatedAtSql) {
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                + "approve_manifest,tootlip) VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',"
                + "TIMESTAMP '2026-12-26 08:00:00'," + createdAtSql + "," + updatedAtSql + ",'PKK-RS',1,0)", id);
    }

    @Test
    void barisYangBelumPernahDiubahIkutResync() {
        String idX = "resync-x-" + UUID.randomUUID();
        String idY = "resync-y-" + UUID.randomUUID();
        String idZ = "resync-z-" + UUID.randomUUID();

        insertRow(idX, OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(1, 'HOUR')", "NULL");
        insertRow(idY, OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(2, 'HOUR')",
                OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(1, 'HOUR')");
        insertRow(idZ, OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(3, 'DAY')", "NULL");

        Timestamp createdX = jdbc.queryForObject(
                "SELECT created_at FROM dock_ship WHERE id = ?", Timestamp.class, idX);
        LocalDateTime since = jdbc.queryForObject(
                "SELECT " + OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(2, 'HOUR') FROM dual",
                Timestamp.class).toLocalDateTime();

        resyncService.resync(new ResyncRequest(null, 1, 10, since));

        List<String> aggregateIds = jdbc.queryForList(
                "SELECT aggregate_id FROM integration_outbox ORDER BY aggregate_id", String.class);
        assertThat(aggregateIds).contains(idX, idY).doesNotContain(idZ);

        Timestamp sourceChangedX = jdbc.queryForObject(
                "SELECT source_changed_at FROM integration_outbox WHERE aggregate_id = ?", Timestamp.class, idX);
        assertThat(sourceChangedX).isEqualTo(createdX);
    }
}
