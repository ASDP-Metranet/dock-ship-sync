package com.asdp.ferizy.dockshipsync.local.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import com.asdp.ferizy.dockshipsync.local.DockShipSynchronizer;
import com.asdp.ferizy.dockshipsync.local.LocalConsumerApplication;
import com.asdp.ferizy.dockshipsync.local.OracleTestDatabase;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-3 K6/K9/§4.5: MERGE upsert mempertahankan kolom manifest dan DB lokal tanpa trigger. */
@SpringBootTest(classes = LocalConsumerApplication.class)
class LocalOracleUpsertAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_ORA_UPSERT");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("site.branch-id", () -> "1");
        r.add("site.harbor-id", () -> "10");
        r.add("spring.jms.listener.auto-startup", () -> "false");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://localhost:1");
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipSynchronizer synchronizer;
    @Autowired JdbcTemplate jdbc;

    @Test
    void upsertDuaKaliMempertahankanKolomManifestDanTanpaTrigger() {
        String id = "ora-upsert-" + UUID.randomUUID();
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 8, 10, 0, 0);
        LocalDateTime t2 = LocalDateTime.of(2026, 12, 8, 11, 0, 0);

        DockShipPayload p1 = new DockShipPayload(
                id, 1, 10, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.00"),
                new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", "A", null, t1, t1.minusHours(1),
                null, null, null, t1, "PKK-1", null, null, null, Boolean.TRUE, Boolean.FALSE);
        DockShipEvent e1 = new DockShipEvent(
                UUID.randomUUID().toString(), DockShipEvent.CURRENT_SCHEMA_VERSION,
                DockShipEventType.UPSERT, id, t1.plusSeconds(1), t1, p1);

        DockShipPayload p2 = new DockShipPayload(
                id, 1, 10, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.00"),
                new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", "B", null, t1, t1.minusHours(1),
                null, null, null, t2, null, null, null, null, null, Boolean.FALSE);
        DockShipEvent e2 = new DockShipEvent(
                UUID.randomUUID().toString(), DockShipEvent.CURRENT_SCHEMA_VERSION,
                DockShipEventType.UPSERT, id, t2.plusSeconds(1), t2, p2);

        synchronizer.synchronize(e1);
        synchronizer.synchronize(e2);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT gs_regu, approve_manifest, id_pkk, updated_at FROM dock_ship WHERE id = ?", id);
        assertThat(row.get("gs_regu")).isEqualTo("B");
        assertThat(((Number) row.get("approve_manifest")).intValue()).isEqualTo(1);
        assertThat(row.get("id_pkk")).isEqualTo("PKK-1");
        assertThat(((Timestamp) row.get("updated_at")).toLocalDateTime()).isEqualTo(t2);

        Integer triggerCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_triggers WHERE table_name = 'DOCK_SHIP'", Integer.class);
        assertThat(triggerCount).isEqualTo(0);
    }
}
