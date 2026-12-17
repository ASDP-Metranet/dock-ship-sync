package com.asdp.ferizy.dockshipsync.contract;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDateTime;

public record DockShipPayload(
        String id,
        @JsonProperty("branch_id") Integer branchId,
        @JsonProperty("harbor_id") Integer harborId,
        @JsonProperty("route_id") BigInteger routeId,
        @JsonProperty("ship_id") Integer shipId,
        @JsonProperty("dock_id") Integer dockId,
        @JsonProperty("dock_price") BigDecimal dockPrice,
        @JsonProperty("ship_grt") BigDecimal shipGrt,
        @JsonProperty("bea_call") Integer beaCall,
        @JsonProperty("bea_sandar") BigDecimal beaSandar,
        @JsonProperty("bea_kepil") Integer beaKepil,
        @JsonProperty("gs_shift") String gsShift,
        @JsonProperty("gs_regu") String gsRegu,
        @JsonProperty("gs_rekap") LocalDateTime gsRekap,
        @JsonProperty("dock_time") LocalDateTime dockTime,
        @JsonProperty("created_at") LocalDateTime createdAt,
        @JsonProperty("pend_hewan") BigDecimal pendHewan,
        @JsonProperty("pend_curah") BigDecimal pendCurah,
        @JsonProperty("pend_pos") BigDecimal pendPos,
        @JsonProperty("updated_at") LocalDateTime updatedAt,
        @JsonProperty("id_pkk") String idPkk,
        @JsonProperty("approved_by_operator") String approvedByOperator,
        @JsonProperty("manifest_approved_at") LocalDateTime manifestApprovedAt,
        @JsonProperty("manifest_document_url") String manifestDocumentUrl,
        @JsonProperty("approve_manifest") Boolean approveManifest,
        Boolean tootlip
) {
}
