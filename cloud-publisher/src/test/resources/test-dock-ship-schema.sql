-- Perkiraan DDL dock_ship untuk test saja (DDL asli tidak ada di repo ini). branch_id/harbor_id dibuat UNSIGNED
-- dan boolean TINYINT(1) untuk menguji konversi tipe Connector/J di DockShipRowMapper.
-- Ganti dengan DDL produksi bila tersedia agar test mencerminkan tipe kolom sebenarnya.
CREATE TABLE IF NOT EXISTS dock_ship (
  id VARCHAR(100) NOT NULL,
  branch_id INT UNSIGNED NULL,
  harbor_id INT UNSIGNED NULL,
  route_id BIGINT NULL,
  ship_id INT NULL,
  dock_id INT NULL,
  dock_price DECIMAL(15,2) NULL,
  ship_grt DECIMAL(10,2) NULL,
  bea_call INT NULL,
  bea_sandar DECIMAL(15,2) NULL,
  bea_kepil INT NULL,
  gs_shift VARCHAR(10) NULL,
  gs_regu VARCHAR(10) NULL,
  gs_rekap DATETIME NULL,
  dock_time DATETIME NULL,
  created_at DATETIME NULL,
  pend_hewan DECIMAL(15,2) NULL,
  pend_curah DECIMAL(15,2) NULL,
  pend_pos DECIMAL(15,2) NULL,
  updated_at DATETIME NULL,
  id_pkk VARCHAR(100) NULL,
  approved_by_operator VARCHAR(100) NULL,
  manifest_approved_at DATETIME NULL,
  manifest_document_url VARCHAR(500) NULL,
  approve_manifest TINYINT(1) NULL,
  tootlip TINYINT(1) NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
