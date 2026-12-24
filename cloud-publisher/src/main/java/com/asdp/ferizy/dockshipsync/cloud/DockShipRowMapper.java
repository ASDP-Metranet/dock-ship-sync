package com.asdp.ferizy.dockshipsync.cloud;

import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.RowMapper;

/**
 * Konversi tipe dibuat toleran terhadap hasil driver Oracle JDBC: kolom NUMBER dikembalikan sebagai BigDecimal
 * (termasuk NUMBER(1) untuk flag boolean dan NUMBER(3)/NUMBER(10) untuk kolom integer).
 */
public class DockShipRowMapper implements RowMapper<DockShipPayload> {
    @Override
    public DockShipPayload mapRow(ResultSet r, int rowNum) throws SQLException {
        BigDecimal routeId = r.getBigDecimal("route_id");
        return new DockShipPayload(
                r.getString("id"),
                integer(r, "branch_id"),
                integer(r, "harbor_id"),
                routeId == null ? null : routeId.toBigInteger(),
                integer(r, "ship_id"),
                integer(r, "dock_id"),
                r.getBigDecimal("dock_price"),
                r.getBigDecimal("ship_grt"),
                integer(r, "bea_call"),
                r.getBigDecimal("bea_sandar"),
                integer(r, "bea_kepil"),
                r.getString("gs_shift"),
                r.getString("gs_regu"),
                timestamp(r, "gs_rekap"),
                timestamp(r, "dock_time"),
                timestamp(r, "created_at"),
                r.getBigDecimal("pend_hewan"),
                r.getBigDecimal("pend_curah"),
                r.getBigDecimal("pend_pos"),
                timestamp(r, "updated_at"),
                r.getString("id_pkk"),
                r.getString("approved_by_operator"),
                timestamp(r, "manifest_approved_at"),
                r.getString("manifest_document_url"),
                bool(r, "approve_manifest"),
                bool(r, "tootlip"));
    }

    private static LocalDateTime timestamp(ResultSet r, String name) throws SQLException {
        Timestamp t = r.getTimestamp(name);
        return t == null ? null : t.toLocalDateTime();
    }

    static Integer integer(ResultSet r, String name) throws SQLException {
        Object v = r.getObject(name);
        if (v == null) return null;
        if (v instanceof Boolean b) return b ? 1 : 0;
        if (v instanceof Number n) {
            try {
                return Math.toIntExact(n.longValue());
            } catch (ArithmeticException e) {
                throw new RowContentException("Nilai kolom " + name + " melebihi rentang Integer: " + n, e);
            }
        }
        throw new RowContentException("Tipe kolom " + name + " tidak didukung: " + v.getClass().getName());
    }

    static Boolean bool(ResultSet r, String name) throws SQLException {
        Object v = r.getObject(name);
        if (v == null) return null;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        if (v instanceof byte[] bytes) {
            for (byte x : bytes) if (x != 0) return true;
            return false;
        }
        if (v instanceof String s) return "1".equals(s.trim()) || "true".equalsIgnoreCase(s.trim());
        throw new RowContentException("Tipe kolom " + name + " tidak didukung: " + v.getClass().getName());
    }
}
