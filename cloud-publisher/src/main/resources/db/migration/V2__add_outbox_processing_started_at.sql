-- Dipakai untuk mengembalikan baris yang tertahan di status PROCESSING (mis. publisher mati setelah klaim).
ALTER TABLE integration_outbox
  ADD COLUMN processing_started_at DATETIME NULL,
  ADD KEY idx_outbox_processing (status, processing_started_at);
