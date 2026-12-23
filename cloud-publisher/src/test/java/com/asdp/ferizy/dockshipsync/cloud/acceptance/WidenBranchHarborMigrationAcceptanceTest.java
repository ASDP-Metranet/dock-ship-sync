package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Tes penerimaan PLAN-4 K2/§4.4: migrasi V6 memperlebar branch_id/harbor_id tanpa menghapus data dan menjaga trigger VALID. */
class WidenBranchHarborMigrationAcceptanceTest {
    private static final String OLD_DDL = """
            -- DDL dock_ship untuk Oracle Database 23ai (PLAN-3 K3), dikonversi dari DDL DB dev lama (berkas dock_ship-dev.sql).
            -- Format PLAN-3 K5: tiap statement diakhiri baris berisi garis miring saja. Dipakai test (spring.sql.init) dan harness (sqlplus).
            CREATE TABLE IF NOT EXISTS dock_ship (
              id VARCHAR2(100 CHAR) NOT NULL,
              branch_id NUMBER(3),
              harbor_id NUMBER(3),
              route_id NUMBER(20),
              ship_id NUMBER(10),
              dock_id NUMBER(10),
              dock_price NUMBER(16,2) NOT NULL,
              ship_grt NUMBER(16,2) NOT NULL,
              bea_call NUMBER(10) DEFAULT 1 NOT NULL,
              bea_sandar NUMBER(16,2) NOT NULL,
              bea_kepil NUMBER(10) DEFAULT 0,
              gs_shift VARCHAR2(255 CHAR),
              gs_regu VARCHAR2(255 CHAR),
              gs_rekap TIMESTAMP(0),
              dock_time TIMESTAMP(0),
              created_at TIMESTAMP(0),
              pend_hewan NUMBER,
              pend_curah NUMBER,
              pend_pos NUMBER,
              updated_at TIMESTAMP(0),
              id_pkk VARCHAR2(100 CHAR),
              approved_by_operator VARCHAR2(120 CHAR),
              manifest_approved_at TIMESTAMP(0),
              manifest_document_url VARCHAR2(255 CHAR),
              approve_manifest NUMBER(1),
              tootlip NUMBER(1),
              CONSTRAINT pk_dock_ship PRIMARY KEY (id)
            )
            /
            CREATE INDEX IF NOT EXISTS dock_ship_searching ON dock_ship (gs_rekap, gs_shift, gs_regu, branch_id, harbor_id, route_id, ship_id)
            /
            CREATE INDEX IF NOT EXISTS idx_dock_ship_cover ON dock_ship (created_at, branch_id, ship_id)
            /
            """;

    @Test
    void v6MemperlebarKolomTanpaMenghapusData() throws Exception {
        OracleTestDatabase.Schema db = OracleTestDatabase.schema("T_WIDEN_MIG_C");
        SingleConnectionDataSource ds = new SingleConnectionDataSource(db.url(), db.user(), db.password(), false);
        try (Connection conn = ds.getConnection()) {
            executeScript(conn, new EncodedResource(
                    new ByteArrayResource(OLD_DDL.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8));
            executeScript(conn, new EncodedResource(
                    new ClassPathResource("db/migration/V5__create_dock_ship_updated_at_trigger.sql"),
                    StandardCharsets.UTF_8));

            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                    + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                    + "approve_manifest,tootlip) VALUES ('row-lama',123,10,1001,25,4,1250000.00,850.50,1,425000.00,0,"
                    + "'1','A',TIMESTAMP '2026-12-23 08:00:00'," + OracleTestDatabase.NOW_WIB + ","
                    + OracleTestDatabase.NOW_WIB + ",'PKK-LAMA',1,0)");

            EncodedResource v6 = new EncodedResource(
                    new ClassPathResource("db/migration/V6__widen_dock_ship_branch_harbor.sql"),
                    StandardCharsets.UTF_8);
            executeScript(conn, v6);
            executeScript(conn, v6);

            Integer branchPrecision = jdbc.queryForObject(
                    "SELECT data_precision FROM user_tab_columns WHERE table_name = 'DOCK_SHIP' AND column_name = 'BRANCH_ID'",
                    Integer.class);
            Integer harborPrecision = jdbc.queryForObject(
                    "SELECT data_precision FROM user_tab_columns WHERE table_name = 'DOCK_SHIP' AND column_name = 'HARBOR_ID'",
                    Integer.class);
            assertThat(branchPrecision).isEqualTo(10);
            assertThat(harborPrecision).isEqualTo(10);

            Map<String, Object> oldRow = jdbc.queryForMap(
                    "SELECT id, branch_id FROM dock_ship WHERE id = 'row-lama'");
            assertThat(oldRow.get("id")).isEqualTo("row-lama");
            assertThat(((Number) oldRow.get("branch_id")).intValue()).isEqualTo(123);

            jdbc.update("INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,"
                    + "bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,"
                    + "approve_manifest,tootlip) VALUES ('row-baru',1011,348,1001,25,4,1250000.00,850.50,1,425000.00,0,"
                    + "'1','A',TIMESTAMP '2026-12-23 08:00:00'," + OracleTestDatabase.NOW_WIB + ","
                    + OracleTestDatabase.NOW_WIB + ",'PKK-BARU',1,0)");

            Integer newBranchId = jdbc.queryForObject(
                    "SELECT branch_id FROM dock_ship WHERE id = 'row-baru'", Integer.class);
            assertThat(newBranchId).isEqualTo(1011);

            String triggerStatus = jdbc.queryForObject(
                    "SELECT status FROM user_objects WHERE object_name = 'TRG_DOCK_SHIP_UPDATED_AT' AND object_type = 'TRIGGER'",
                    String.class);
            assertThat(triggerStatus).isEqualTo("VALID");
        } finally {
            ds.destroy();
        }
    }

    private static void executeScript(Connection conn, EncodedResource resource) {
        ScriptUtils.executeSqlScript(
                conn,
                resource,
                false,
                false,
                ScriptUtils.DEFAULT_COMMENT_PREFIX,
                "/",
                ScriptUtils.DEFAULT_BLOCK_COMMENT_START_DELIMITER,
                ScriptUtils.DEFAULT_BLOCK_COMMENT_END_DELIMITER);
    }
}
