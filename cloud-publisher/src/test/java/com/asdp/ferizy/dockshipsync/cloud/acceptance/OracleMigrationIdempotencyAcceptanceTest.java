package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Tes penerimaan PLAN-3 K5/§4.5: DDL dan migrasi cloud Oracle idempoten bila dijalankan dua kali. */
class OracleMigrationIdempotencyAcceptanceTest {
    private static final String[] SCRIPTS = {
        "test-dock-ship-schema.sql",
        "db/migration/V1__create_integration_outbox.sql",
        "db/migration/V2__create_integration_poll_checkpoint.sql",
        "db/migration/V3__create_integration_poll_error.sql",
        "db/migration/V4__add_dock_ship_updated_at_index.sql",
        "db/migration/V5__create_dock_ship_updated_at_trigger.sql"
    };

    @Test
    void skripCloudBisaDijalankanDuaKali() {
        OracleTestDatabase.Schema db = OracleTestDatabase.schema("T_ORA_MIG_C");

        OracleTestDatabase.runScripts(db, SCRIPTS);
        OracleTestDatabase.runScripts(db, SCRIPTS);

        SingleConnectionDataSource ds = new SingleConnectionDataSource(db.url(), db.user(), db.password(), false);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            List<String> tables = jdbc.queryForList("SELECT table_name FROM user_tables", String.class);
            assertThat(tables).contains(
                    "DOCK_SHIP",
                    "INTEGRATION_OUTBOX",
                    "INTEGRATION_POLL_CHECKPOINT",
                    "INTEGRATION_POLL_ERROR");

            String triggerStatus = jdbc.queryForObject(
                    "SELECT status FROM user_triggers WHERE trigger_name = 'TRG_DOCK_SHIP_UPDATED_AT'",
                    String.class);
            assertThat(triggerStatus).isEqualTo("ENABLED");

            String objectStatus = jdbc.queryForObject(
                    "SELECT status FROM user_objects WHERE object_name = 'TRG_DOCK_SHIP_UPDATED_AT' AND object_type = 'TRIGGER'",
                    String.class);
            assertThat(objectStatus).isEqualTo("VALID");

            List<String> triggerErrors = jdbc.queryForList(
                    "SELECT text FROM user_errors WHERE name = 'TRG_DOCK_SHIP_UPDATED_AT'",
                    String.class);
            assertThat(triggerErrors).isEmpty();

            Integer idxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM user_indexes WHERE index_name = 'IDX_DOCK_SHIP_UPDATED_AT_ID'",
                    Integer.class);
            assertThat(idxCount).isEqualTo(1);
        } finally {
            ds.destroy();
        }
    }
}
