package com.asdp.ferizy.dockshipsync.cloud;

import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DockShipRepository {
    private static final String COLUMNS = "id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,manifest_approved_at,manifest_document_url,approve_manifest,tootlip";
    private final JdbcTemplate jdbc;
    public DockShipRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public Optional<DockShipPayload> findById(String id) { return jdbc.query("SELECT "+COLUMNS+" FROM dock_ship WHERE id=?", new DockShipRowMapper(), id).stream().findFirst(); }
}
