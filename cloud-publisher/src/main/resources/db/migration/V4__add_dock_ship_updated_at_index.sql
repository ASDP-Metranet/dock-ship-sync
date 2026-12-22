-- Indeks untuk query poller berdasarkan (updated_at, id) pada tabel bisnis dock_ship.
-- Di produksi, koordinasikan dengan DBA sebelum menerapkan; lewati bila indeks setara sudah ada.
CREATE INDEX IF NOT EXISTS idx_dock_ship_updated_at_id ON dock_ship (updated_at, id)
/
