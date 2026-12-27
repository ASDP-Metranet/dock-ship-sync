-- DDL dock_ship untuk Oracle Database 23ai (PLAN-3 K3, PLAN-4 K1, PLAN-6 K4), dikonversi dari DDL DB dev lama (berkas dock_ship-dev.sql).
-- Format PLAN-3 K5: tiap statement diakhiri baris berisi garis miring saja. Dipakai test (spring.sql.init) dan harness (sqlplus).
CREATE TABLE IF NOT EXISTS dock_ship (
  id VARCHAR2(100 CHAR) NOT NULL,
  branch_id NUMBER(10),
  harbor_id NUMBER(10),
  route_id NUMBER(20),
  ship_id NUMBER(10),
  dock_id NUMBER(10),
  dock_price NUMBER(16,2) NOT NULL,
  ship_grt NUMBER(16,2) NOT NULL,
  bea_call NUMBER(10) DEFAULT 1 NOT NULL,
  bea_sandar NUMBER(16,2) NOT NULL,
  bea_kepil NUMBER(10) DEFAULT 0,
  gs_shift VARCHAR2(255 CHAR),
  gs_regu VARCHAR2(255 CHAR),
  gs_rekap TIMESTAMP(0),
  dock_time TIMESTAMP(0),
  created_at TIMESTAMP(0) DEFAULT CAST(SYSTIMESTAMP AT TIME ZONE 'Asia/Jakarta' AS TIMESTAMP(0)),
  pend_hewan NUMBER,
  pend_curah NUMBER,
  pend_pos NUMBER,
  updated_at TIMESTAMP(0),
  id_pkk VARCHAR2(100 CHAR),
  approved_by_operator VARCHAR2(120 CHAR),
  manifest_approved_at TIMESTAMP(0),
  manifest_document_url VARCHAR2(255 CHAR),
  approve_manifest NUMBER(1),
  tootlip NUMBER(1),
  CONSTRAINT pk_dock_ship PRIMARY KEY (id)
)
/
CREATE INDEX IF NOT EXISTS dock_ship_searching ON dock_ship (gs_rekap, gs_shift, gs_regu, branch_id, harbor_id, route_id, ship_id)
/
CREATE INDEX IF NOT EXISTS idx_dock_ship_cover ON dock_ship (created_at, branch_id, ship_id)
/
