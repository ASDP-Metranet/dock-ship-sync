package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.DockShipChangePoller;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-3 K8/K10/§4.5: checkpoint awal ' ', urutan keyset BINARY lintas huruf dan angka. */
@SpringBootTest(classes = CloudPublisherApplication.class)
class OracleKeysetOrderAcceptanceTest {
    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_ORA_KEYSET");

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

    @Test
    void checkpointAwalMembacaSemuaIdTermasukHurufDanAngka() throws Exception {
        jdbc.update("DELETE FROM dock_ship");
        jdbc.update("DELETE FROM integration_outbox");
        jdbc.update("DELETE FROM integration_poll_checkpoint");

        // Poll pertama menginisialisasi checkpoint dengan last_id = ' ' tanpa error.
        assertThat(poller.pollOnce()).isEqualTo(0);

        Thread.sleep(1100);

        List<String> expectedIds = List.of(
                "20261121143816014916800",
                "20261121193521086947200",
                "DUMMY-ADMIN-MIX-20261110",
                "DUMMY-MANIFEST-PED-20261110",
                "abc-lower-1");
        Timestamp sameUpdatedAt = Timestamp.valueOf(LocalDateTime.now(WIB).withNano(0));
        for (String id : expectedIds) {
            jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,"
                    + "gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip) "
                    + "VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',TIMESTAMP '2026-12-08 08:00:00',"
                    + "TIMESTAMP '2026-12-08 07:00:00',?,'PKK-1',1,0)", id, sameUpdatedAt);
        }

        for (int i = 0; i < 10; i++) {
            if (poller.pollOnce() == 0) {
                break;
            }
        }

        List<String> enqueued = jdbc.queryForList(
                "SELECT DISTINCT aggregate_id FROM integration_outbox", String.class);
        assertThat(enqueued).containsExactlyInAnyOrderElementsOf(expectedIds);

        String nlsSort = jdbc.queryForObject(
                "SELECT value FROM nls_session_parameters WHERE parameter = 'NLS_SORT'", String.class);
        String nlsComp = jdbc.queryForObject(
                "SELECT value FROM nls_session_parameters WHERE parameter = 'NLS_COMP'", String.class);
        assertThat(nlsSort).isEqualTo("BINARY");
        assertThat(nlsComp).isEqualTo("BINARY");
    }
}
