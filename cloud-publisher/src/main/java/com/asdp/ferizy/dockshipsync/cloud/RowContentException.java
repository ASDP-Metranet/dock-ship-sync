package com.asdp.ferizy.dockshipsync.cloud;

import java.sql.SQLException;

/**
 * Isi satu baris dock_ship tidak bisa dipetakan ke event (mis. nilai di luar rentang Integer, tipe kolom tidak didukung,
 * atau JSON event gagal dibuat). Hanya kesalahan jenis ini yang boleh dilewati poller (PLAN-2 K2); kesalahan SQL
 * atau koneksi bukan RowContentException dan tetap membatalkan batch.
 * Turunan SQLException agar DockShipRowMapper tetap memenuhi kontrak RowMapper.
 */
public class RowContentException extends SQLException {
    public RowContentException(String message) {
        super(message);
    }

    public RowContentException(String message, Throwable cause) {
        super(message, cause);
    }
}
