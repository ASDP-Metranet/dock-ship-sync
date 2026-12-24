package com.asdp.ferizy.dockshipsync.local;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import com.asdp.ferizy.dockshipsync.local.EventOrdering.AppliedVersion;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DockShipSynchronizer {
    public enum Outcome { APPLIED, DUPLICATE, IGNORED_OLD_EVENT }

    private static final String NOW_WIB = "CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0))";

    private static final String UPSERT_SQL = """
            MERGE INTO dock_ship t
            USING (
              SELECT ? AS id, ? AS branch_id, ? AS harbor_id, ? AS route_id, ? AS ship_id, ? AS dock_id,
                     ? AS dock_price, ? AS ship_grt, ? AS bea_call, ? AS bea_sandar, ? AS bea_kepil,
                     ? AS gs_shift, ? AS gs_regu, ? AS gs_rekap, ? AS dock_time, ? AS created_at,
                     ? AS pend_hewan, ? AS pend_curah, ? AS pend_pos, ? AS updated_at,
                     ? AS id_pkk, ? AS approved_by_operator, ? AS manifest_approved_at,
                     ? AS manifest_document_url, ? AS approve_manifest, ? AS tootlip
              FROM dual
            ) s
            ON (t.id = s.id)
            WHEN MATCHED THEN UPDATE SET
              t.branch_id = s.branch_id,
              t.harbor_id = s.harbor_id,
              t.route_id = s.route_id,
              t.ship_id = s.ship_id,
              t.dock_id = s.dock_id,
              t.dock_price = s.dock_price,
              t.ship_grt = s.ship_grt,
              t.bea_call = s.bea_call,
              t.bea_sandar = s.bea_sandar,
              t.bea_kepil = s.bea_kepil,
              t.gs_shift = s.gs_shift,
              t.gs_regu = s.gs_regu,
              t.gs_rekap = s.gs_rekap,
              t.dock_time = s.dock_time,
              t.created_at = s.created_at,
              t.pend_hewan = s.pend_hewan,
              t.pend_curah = s.pend_curah,
              t.pend_pos = s.pend_pos,
              t.updated_at = s.updated_at,
              t.id_pkk = COALESCE(s.id_pkk, t.id_pkk),
              t.approved_by_operator = COALESCE(s.approved_by_operator, t.approved_by_operator),
              t.manifest_approved_at = COALESCE(s.manifest_approved_at, t.manifest_approved_at),
              t.manifest_document_url = COALESCE(s.manifest_document_url, t.manifest_document_url),
              t.approve_manifest = COALESCE(s.approve_manifest, t.approve_manifest),
              t.tootlip = COALESCE(s.tootlip, t.tootlip)
            WHEN NOT MATCHED THEN INSERT (
              id, branch_id, harbor_id, route_id, ship_id, dock_id, dock_price, ship_grt,
              bea_call, bea_sandar, bea_kepil, gs_shift, gs_regu, gs_rekap, dock_time, created_at,
              pend_hewan, pend_curah, pend_pos, updated_at, id_pkk, approved_by_operator,
              manifest_approved_at, manifest_document_url, approve_manifest, tootlip
            ) VALUES (
              s.id, s.branch_id, s.harbor_id, s.route_id, s.ship_id, s.dock_id, s.dock_price, s.ship_grt,
              s.bea_call, s.bea_sandar, s.bea_kepil, s.gs_shift, s.gs_regu, s.gs_rekap, s.dock_time, s.created_at,
              s.pend_hewan, s.pend_curah, s.pend_pos, s.updated_at, s.id_pkk, s.approved_by_operator,
              s.manifest_approved_at, s.manifest_document_url, s.approve_manifest, s.tootlip
            )
            """;

    private final JdbcTemplate jdbc;
    private final SiteProperties site;

    DockShipSynchronizer(JdbcTemplate jdbc, SiteProperties site) {
        this.jdbc = jdbc;
        this.site = site;
    }

    /**
     * Menerapkan satu event. {@link RejectedEventException} dilempar sebelum ada penulisan apa pun
     * untuk event yang tidak valid; exception lain (mis. database tidak tersedia) bersifat sementara
     * dan membuat pesan JMS dikirim ulang.
     */
    @Transactional
    public Outcome synchronize(DockShipEvent event) {
        DockShipEventValidator.validate(event, site);
        DockShipPayload d = event.data();

        // Kunci baris state per dock_ship.id: consumer paralel untuk id yang sama menunggu di sini,
        // sehingga pemeriksaan urutan dan upsert tidak saling mendahului.
        try {
            jdbc.update("INSERT INTO integration_sync_state(aggregate_id) VALUES(?)", d.id());
        } catch (DuplicateKeyException ignored) {
            // Baris state sudah ada; consumer paralel antre pada SELECT ... FOR UPDATE di bawah.
        }
        AppliedVersion applied = jdbc.query(
                "SELECT source_updated_at, occurred_at FROM integration_sync_state WHERE aggregate_id=? FOR UPDATE",
                r -> r.next() ? new AppliedVersion(toLocal(r.getTimestamp(1)), toLocal(r.getTimestamp(2))) : AppliedVersion.NONE,
                d.id());

        // Diperiksa setelah memegang kunci agar duplikat yang datang bersamaan tidak lolos keduanya.
        if (alreadyProcessed(event.eventId())) return Outcome.DUPLICATE;

        LocalDateTime localUpdatedAt = applied.exists() ? null : jdbc.query(
                "SELECT updated_at FROM dock_ship WHERE id=?",
                r -> r.next() ? toLocal(r.getTimestamp(1)) : null,
                d.id());

        if (EventOrdering.isStale(event.sourceUpdatedAt(), event.occurredAt(), applied, localUpdatedAt)) {
            inbox(event, "IGNORED_OLD_EVENT");
            return Outcome.IGNORED_OLD_EVENT;
        }

        upsert(d);
        jdbc.update(
                "UPDATE integration_sync_state SET last_event_id=?, source_updated_at=?, occurred_at=?, applied_at=" + NOW_WIB
                        + " WHERE aggregate_id=?",
                event.eventId(),
                new SqlParameterValue(Types.TIMESTAMP, toTs(event.sourceUpdatedAt())),
                new SqlParameterValue(Types.TIMESTAMP, toTs(EventOrdering.normalize(event.occurredAt()))),
                d.id());
        inbox(event, "SUCCESS");
        return Outcome.APPLIED;
    }

    private boolean alreadyProcessed(String eventId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM integration_inbox WHERE event_id=?", Integer.class, eventId);
        return count != null && count > 0;
    }

    private void inbox(DockShipEvent e, String status) {
        jdbc.update("INSERT INTO integration_inbox(event_id,aggregate_id,status,processed_at) VALUES(?,?,?," + NOW_WIB + ")",
                e.eventId(), e.data().id(), status);
    }

    private void upsert(DockShipPayload d) {
        jdbc.update(UPSERT_SQL,
                new SqlParameterValue(Types.VARCHAR, d.id()),
                new SqlParameterValue(Types.INTEGER, d.branchId()),
                new SqlParameterValue(Types.INTEGER, d.harborId()),
                new SqlParameterValue(Types.NUMERIC, d.routeId() == null ? null : new BigDecimal(d.routeId())),
                new SqlParameterValue(Types.INTEGER, d.shipId()),
                new SqlParameterValue(Types.INTEGER, d.dockId()),
                new SqlParameterValue(Types.DECIMAL, d.dockPrice()),
                new SqlParameterValue(Types.DECIMAL, d.shipGrt()),
                new SqlParameterValue(Types.INTEGER, d.beaCall()),
                new SqlParameterValue(Types.DECIMAL, d.beaSandar()),
                new SqlParameterValue(Types.INTEGER, d.beaKepil()),
                new SqlParameterValue(Types.VARCHAR, d.gsShift()),
                new SqlParameterValue(Types.VARCHAR, d.gsRegu()),
                new SqlParameterValue(Types.TIMESTAMP, toTs(d.gsRekap())),
                new SqlParameterValue(Types.TIMESTAMP, toTs(d.dockTime())),
                new SqlParameterValue(Types.TIMESTAMP, toTs(d.createdAt())),
                new SqlParameterValue(Types.DECIMAL, d.pendHewan()),
                new SqlParameterValue(Types.DECIMAL, d.pendCurah()),
                new SqlParameterValue(Types.DECIMAL, d.pendPos()),
                new SqlParameterValue(Types.TIMESTAMP, toTs(d.updatedAt())),
                new SqlParameterValue(Types.VARCHAR, d.idPkk()),
                new SqlParameterValue(Types.VARCHAR, d.approvedByOperator()),
                new SqlParameterValue(Types.TIMESTAMP, toTs(d.manifestApprovedAt())),
                new SqlParameterValue(Types.VARCHAR, d.manifestDocumentUrl()),
                new SqlParameterValue(Types.INTEGER, toFlag(d.approveManifest())),
                new SqlParameterValue(Types.INTEGER, toFlag(d.tootlip())));
    }

    private static Timestamp toTs(LocalDateTime dt) {
        return dt == null ? null : Timestamp.valueOf(dt);
    }

    private static Integer toFlag(Boolean value) {
        return value == null ? null : (value ? 1 : 0);
    }

    private static LocalDateTime toLocal(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }
}
