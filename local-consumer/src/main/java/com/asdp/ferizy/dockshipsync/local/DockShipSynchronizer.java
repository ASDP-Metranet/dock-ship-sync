package com.asdp.ferizy.dockshipsync.local;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import com.asdp.ferizy.dockshipsync.local.EventOrdering.AppliedVersion;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DockShipSynchronizer {
    public enum Outcome { APPLIED, DUPLICATE, IGNORED_OLD_EVENT }

    private static final String UPSERT_SQL = """
            INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,gs_shift,gs_regu,gs_rekap,dock_time,created_at,pend_hewan,pend_curah,pend_pos,updated_at,id_pkk,approved_by_operator,manifest_approved_at,manifest_document_url,approve_manifest,tootlip)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE branch_id=VALUES(branch_id),harbor_id=VALUES(harbor_id),route_id=VALUES(route_id),ship_id=VALUES(ship_id),dock_id=VALUES(dock_id),dock_price=VALUES(dock_price),ship_grt=VALUES(ship_grt),bea_call=VALUES(bea_call),bea_sandar=VALUES(bea_sandar),bea_kepil=VALUES(bea_kepil),gs_shift=VALUES(gs_shift),gs_regu=VALUES(gs_regu),gs_rekap=VALUES(gs_rekap),dock_time=VALUES(dock_time),created_at=VALUES(created_at),pend_hewan=VALUES(pend_hewan),pend_curah=VALUES(pend_curah),pend_pos=VALUES(pend_pos),updated_at=VALUES(updated_at),id_pkk=COALESCE(VALUES(id_pkk),id_pkk),approved_by_operator=COALESCE(VALUES(approved_by_operator),approved_by_operator),manifest_approved_at=COALESCE(VALUES(manifest_approved_at),manifest_approved_at),manifest_document_url=COALESCE(VALUES(manifest_document_url),manifest_document_url),approve_manifest=COALESCE(VALUES(approve_manifest),approve_manifest),tootlip=COALESCE(VALUES(tootlip),tootlip)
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
        jdbc.update("INSERT INTO integration_sync_state(aggregate_id) VALUES(?) ON DUPLICATE KEY UPDATE aggregate_id=aggregate_id", d.id());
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
        jdbc.update("UPDATE integration_sync_state SET last_event_id=?, source_updated_at=?, occurred_at=?, applied_at=NOW() WHERE aggregate_id=?",
                event.eventId(), event.sourceUpdatedAt(), EventOrdering.normalize(event.occurredAt()), d.id());
        inbox(event, "SUCCESS");
        return Outcome.APPLIED;
    }

    private boolean alreadyProcessed(String eventId) {
        return Boolean.TRUE.equals(jdbc.query("SELECT EXISTS(SELECT 1 FROM integration_inbox WHERE event_id=?)",
                r -> r.next() && r.getBoolean(1), eventId));
    }

    private void inbox(DockShipEvent e, String status) {
        jdbc.update("INSERT INTO integration_inbox(event_id,aggregate_id,status,processed_at) VALUES(?,?,?,NOW())",
                e.eventId(), e.data().id(), status);
    }

    private void upsert(DockShipPayload d) {
        jdbc.update(UPSERT_SQL, d.id(), d.branchId(), d.harborId(), d.routeId(), d.shipId(), d.dockId(), d.dockPrice(), d.shipGrt(),
                d.beaCall(), d.beaSandar(), d.beaKepil(), d.gsShift(), d.gsRegu(), d.gsRekap(), d.dockTime(), d.createdAt(),
                d.pendHewan(), d.pendCurah(), d.pendPos(), d.updatedAt(), d.idPkk(), d.approvedByOperator(),
                d.manifestApprovedAt(), d.manifestDocumentUrl(), d.approveManifest(), d.tootlip());
    }

    private static LocalDateTime toLocal(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }
}
