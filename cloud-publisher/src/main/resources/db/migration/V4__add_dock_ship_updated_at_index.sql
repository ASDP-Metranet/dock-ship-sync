-- Indeks untuk query poller berdasarkan (updated_at, id) pada tabel bisnis dock_ship.
-- Koordinasikan dengan DBA sebelum menerapkan di produksi; lewati bila indeks setara sudah ada.
ALTER TABLE dock_ship ADD KEY idx_dock_ship_updated_at_id (updated_at, id);
