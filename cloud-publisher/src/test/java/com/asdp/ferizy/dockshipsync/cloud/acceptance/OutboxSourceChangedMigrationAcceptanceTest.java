package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Tes penerimaan PLAN-6 K2/K4/§4.5: DDL + V1–V8 idempoten bila dijalankan dua kali. */
class OutboxSourceChangedMigrationAcceptanceTest {
    private static final String[] SCRIPTS = {
        "test-dock-ship-schema.sql",
        "db/migration/V1__create_integration_outbox.sql",
        "db/migration/V2__create_integration_poll_checkpoint.sql",
        "db/migration/V3__create_integration_poll_error.sql",
        "db/migration/V4__add_dock_ship_updated_at_index.sql",
        "db/migration/V5__create_dock_ship_updated_at_trigger.sql",
        "db/migration/V6__widen_dock_ship_branch_harbor.sql",
        "db/migration/V7__add_outbox_source_changed_at.sql",
        "db/migration/V8__default_dock_ship_created_at.sql"
    };

    @Test
    void v7DanV8BisaDijalankanDuaKali() throws Exception {
        OracleTestDatabase.Schema db = OracleTestDatabase.schema("T_V7V8_MIG");
        SingleConnectionDataSource ds = new SingleConnectionDataSource(db.url(), db.user(), db.password(), false);
        try (Connection conn = ds.getConnection()) {
            for (int run = 0; run < 2; run++) {
                for (String script : SCRIPTS) {
                    ScriptUtils.executeSqlScript(
                            conn,
                            new EncodedResource(new ClassPathResource(script), StandardCharsets.UTF_8),
                            false,
                            false,
                            ScriptUtils.DEFAULT_COMMENT_PREFIX,
                            "/",
                            ScriptUtils.DEFAULT_BLOCK_COMMENT_START_DELIMITER,
                            ScriptUtils.DEFAULT_BLOCK_COMMENT_END_DELIMITER);
                }
            }

            JdbcTemplate jdbc = new JdbcTemplate(ds);
            Integer colCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM user_tab_columns WHERE table_name = 'INTEGRATION_OUTBOX' AND column_name = 'SOURCE_CHANGED_AT'",
                    Integer.class);
            assertThat(colCount).isEqualTo(1);

            Integer idxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM user_indexes WHERE index_name = 'IDX_OUTBOX_SOURCE_CHANGED'",
                    Integer.class);
            assertThat(idxCount).isEqualTo(1);

            String dataDefault = jdbc.queryForObject(
                    "SELECT data_default FROM user_tab_columns WHERE table_name = 'DOCK_SHIP' AND column_name = 'CREATED_AT'",
                    String.class);
            assertThat(dataDefault).isNotBlank();

            jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                    + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,id_pkk,approve_manifest,tootlip) "
                    + "VALUES ('row-def-created',1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',"
                    + "TIMESTAMP '2026-12-26 08:00:00','PKK-DEF',1,0)");

            Timestamp createdAt = jdbc.queryForObject(
                    "SELECT created_at FROM dock_ship WHERE id = 'row-def-created'", Timestamp.class);
            Timestamp nowWib = jdbc.queryForObject(
                    "SELECT " + OracleTestDatabase.NOW_WIB + " FROM dual", Timestamp.class);
            assertThat(createdAt).isNotNull();
            assertThat(Math.abs(Duration.between(createdAt.toLocalDateTime(), nowWib.toLocalDateTime()).getSeconds()))
                    .isLessThanOrEqualTo(5L);

            String triggerStatus = jdbc.queryForObject(
                    "SELECT status FROM user_objects WHERE object_name = 'TRG_DOCK_SHIP_UPDATED_AT' AND object_type = 'TRIGGER'",
                    String.class);
            assertThat(triggerStatus).isEqualTo("VALID");
        } finally {
            ds.destroy();
        }
    }
}
