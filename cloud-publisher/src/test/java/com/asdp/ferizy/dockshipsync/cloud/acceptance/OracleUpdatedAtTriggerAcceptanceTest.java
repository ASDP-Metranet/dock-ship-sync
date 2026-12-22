package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.DockShipChangePoller;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-3 K6/§4.5: trigger trg_dock_ship_updated_at selalu mengisi updated_at jam WIB. */
@SpringBootTest(classes = CloudPublisherApplication.class)
class OracleUpdatedAtTriggerAcceptanceTest {
    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_ORA_TRG");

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

    @BeforeEach
    void resetState() {
        jdbc.update("DELETE FROM dock_ship");
        jdbc.update("DELETE FROM integration_outbox");
        jdbc.update("DELETE FROM integration_poll_checkpoint");
        jdbc.update("INSERT INTO integration_poll_checkpoint(poller_name,last_updated_at,last_id,updated_at) "
                + "VALUES('dock_ship',TIMESTAMP '2020-01-01 00:00:00',' '," + OracleTestDatabase.NOW_WIB + ")");
        jdbc.update("INSERT INTO integration_poll_checkpoint(poller_name,last_updated_at,last_id,updated_at) "
                + "VALUES('dock_ship_created',TIMESTAMP '2020-01-01 00:00:00',' '," + OracleTestDatabase.NOW_WIB + ")");
    }

    private void insertOldRow(String id) {
        jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,"
                + "gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip) "
                + "VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',TIMESTAMP '2020-01-01 08:00:00',"
                + "TIMESTAMP '2020-01-01 07:00:00',TIMESTAMP '2020-01-01 00:00:00','PKK-1',1,0)", id);
    }

    @Test
    void updateTanpaUpdatedAtMengisiJamWibDanTertangkapPoller() {
        String id = "trg-auto-1";
        insertOldRow(id);

        jdbc.update("UPDATE dock_ship SET gs_regu = 'B' WHERE id = ?", id);

        Timestamp ts = jdbc.queryForObject("SELECT updated_at FROM dock_ship WHERE id = ?", Timestamp.class, id);
        assertThat(ts).isNotNull();
        LocalDateTime nowWib = LocalDateTime.now(WIB);
        assertThat(Duration.between(ts.toLocalDateTime(), nowWib).abs())
                .as("updated_at seharusnya berada dalam ±5 detik dari jam WIB")
                .isLessThanOrEqualTo(Duration.ofSeconds(5));

        poller.pollOnce();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_outbox WHERE aggregate_id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void updateDenganUpdatedAtLamaTetapDitimpaTrigger() {
        String id = "trg-override-1";
        insertOldRow(id);

        jdbc.update("UPDATE dock_ship SET updated_at = TIMESTAMP '2020-01-01 00:00:00', gs_regu = 'C' WHERE id = ?", id);

        Timestamp ts = jdbc.queryForObject("SELECT updated_at FROM dock_ship WHERE id = ?", Timestamp.class, id);
        assertThat(ts).isNotNull();
        LocalDateTime nowWib = LocalDateTime.now(WIB);
        assertThat(Duration.between(ts.toLocalDateTime(), nowWib).abs())
                .as("updated_at lama seharusnya tetap ditimpa trigger ke jam WIB sekarang")
                .isLessThanOrEqualTo(Duration.ofSeconds(5));
    }
}
