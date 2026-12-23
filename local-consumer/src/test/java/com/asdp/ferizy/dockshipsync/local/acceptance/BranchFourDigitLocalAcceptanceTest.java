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
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Tes penerimaan PLAN-4 K1/K3/§4.4: sinkronisasi cabang 4 digit (1011/348) ke DB lokal. */
@SpringBootTest(classes = LocalConsumerApplication.class)
class BranchFourDigitLocalAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_BRANCH_4D_L");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("site.branch-id", () -> "1011");
        r.add("site.harbor-id", () -> "348");
        r.add("spring.jms.listener.auto-startup", () -> "false");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://localhost:1");
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired DockShipSynchronizer synchronizer;
    @Autowired JdbcTemplate jdbc;

    @Test
    void sinkronCabangEmpatDigit() {
        String id = "branch-4d-local-" + UUID.randomUUID();
        LocalDateTime t1 = LocalDateTime.of(2026, 12, 23, 10, 0, 0);

        DockShipPayload payload = new DockShipPayload(
                id, 1011, 348, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.00"),
                new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", "A", null, t1, t1.minusHours(1),
                null, null, null, t1, "PKK-4D", null, null, null, Boolean.TRUE, Boolean.FALSE);
        DockShipEvent event = new DockShipEvent(
                UUID.randomUUID().toString(), DockShipEvent.CURRENT_SCHEMA_VERSION,
                DockShipEventType.UPSERT, id, t1.plusSeconds(1), t1, payload);

        DockShipSynchronizer.Outcome outcome = synchronizer.synchronize(event);

        assertThat(outcome).isEqualTo(DockShipSynchronizer.Outcome.APPLIED);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT branch_id, harbor_id FROM dock_ship WHERE id = ?", id);
        assertThat(((Number) row.get("branch_id")).intValue()).isEqualTo(1011);
        assertThat(((Number) row.get("harbor_id")).intValue()).isEqualTo(348);
    }
}
