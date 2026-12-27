package com.asdp.ferizy.dockshipsync.cloud;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.oracle.OracleContainer;

/**
 * Container Oracle Free 23ai tunggal per JVM modul cloud-publisher (PLAN-3 K12).
 * Tiap kelas test memakai schema (user Oracle) sendiri agar terisolasi tanpa menyalakan ulang container.
 */
public final class OracleTestDatabase {
    public static final String IMAGE = "gvenzl/oracle-free:23-slim-faststart";
    public static final String NOW_WIB = "CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))";
    public static final String ALL_SCRIPTS = "classpath:test-dock-ship-schema.sql,"
            + "classpath:db/migration/V1__create_integration_outbox.sql,"
            + "classpath:db/migration/V2__create_integration_poll_checkpoint.sql,"
            + "classpath:db/migration/V3__create_integration_poll_error.sql,"
            + "classpath:db/migration/V4__add_dock_ship_updated_at_index.sql,"
            + "classpath:db/migration/V5__create_dock_ship_updated_at_trigger.sql,"
            + "classpath:db/migration/V6__widen_dock_ship_branch_harbor.sql,"
            + "classpath:db/migration/V7__add_outbox_source_changed_at.sql,"
            + "classpath:db/migration/V8__default_dock_ship_created_at.sql";

    private static final OracleContainer ORACLE = new OracleContainer(IMAGE)
            .withEnv("TZ", "Asia/Jakarta");

    static {
        ORACLE.start();
    }

    private OracleTestDatabase() {}

    public record Schema(String url, String user, String password) {}

    public static synchronized Schema schema(String nama) {
        String user = nama.trim().toUpperCase(Locale.ROOT);
        String password = "P" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        try (Connection conn = DriverManager.getConnection(ORACLE.getJdbcUrl(), "SYSTEM", ORACLE.getPassword());
             Statement st = conn.createStatement()) {
            try {
                st.execute("DROP USER " + user + " CASCADE");
            } catch (SQLException e) {
                if (e.getErrorCode() != 1918) {
                    throw e;
                }
            }
            st.execute("CREATE USER " + user + " IDENTIFIED BY \"" + password + "\" QUOTA UNLIMITED ON USERS");
            st.execute("GRANT CREATE SESSION, CREATE TABLE, CREATE TRIGGER, CREATE SEQUENCE TO " + user);
        } catch (SQLException e) {
            throw new IllegalStateException("Gagal menyiapkan schema Oracle test " + user, e);
        }
        return new Schema(ORACLE.getJdbcUrl(), user, password);
    }

    public static void register(DynamicPropertyRegistry r, Schema s, String scripts) {
        r.add("spring.datasource.url", s::url);
        r.add("spring.datasource.username", s::user);
        r.add("spring.datasource.password", s::password);
        r.add("spring.datasource.hikari.maximum-pool-size", () -> "3");
        r.add("spring.datasource.hikari.minimum-idle", () -> "1");
        r.add("spring.sql.init.mode", () -> "always");
        r.add("spring.sql.init.separator", () -> "/");
        r.add("spring.sql.init.schema-locations", () -> scripts);
    }

    public static void runScripts(Schema s, String... classpathLocations) {
        SingleConnectionDataSource ds = new SingleConnectionDataSource(s.url(), s.user(), s.password(), false);
        try {
            ResourceDatabasePopulator populator = new ResourceDatabasePopulator();
            populator.setSeparator("/");
            for (String loc : classpathLocations) {
                populator.addScript(new ClassPathResource(loc));
            }
            populator.execute(ds);
        } finally {
            ds.destroy();
        }
    }
}
