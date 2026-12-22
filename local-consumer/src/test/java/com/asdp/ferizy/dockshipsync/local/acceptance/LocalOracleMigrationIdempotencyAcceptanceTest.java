package com.asdp.ferizy.dockshipsync.local.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.local.OracleTestDatabase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Tes penerimaan PLAN-3 K5/K6/§4.5: DDL dan migrasi lokal Oracle idempoten dan tanpa trigger. */
class LocalOracleMigrationIdempotencyAcceptanceTest {
    private static final String[] SCRIPTS = {
        "test-dock-ship-schema.sql",
        "db/migration/V1__create_integration_inbox.sql",
        "db/migration/V2__create_integration_sync_state.sql"
    };

    @Test
    void skripLokalBisaDijalankanDuaKali() {
        OracleTestDatabase.Schema db = OracleTestDatabase.schema("T_ORA_MIG_L");

        OracleTestDatabase.runScripts(db, SCRIPTS);
        OracleTestDatabase.runScripts(db, SCRIPTS);

        SingleConnectionDataSource ds = new SingleConnectionDataSource(db.url(), db.user(), db.password(), false);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            List<String> tables = jdbc.queryForList("SELECT table_name FROM user_tables", String.class);
            assertThat(tables).contains(
                    "DOCK_SHIP",
                    "INTEGRATION_INBOX",
                    "INTEGRATION_SYNC_STATE");

            Integer triggerCount = jdbc.queryForObject("SELECT COUNT(*) FROM user_triggers", Integer.class);
            assertThat(triggerCount).isEqualTo(0);
        } finally {
            ds.destroy();
        }
    }
}
