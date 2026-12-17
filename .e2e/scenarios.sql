-- A. duplikat: event yang sama dipublikasikan ulang
UPDATE integration_outbox SET status='PENDING', next_attempt_at=NOW(), published_at=NULL
WHERE event_id='11111111-2222-3333-4444-555555555555';

-- B. event lama (source_updated_at lebih tua) -> harus IGNORED_OLD_EVENT
INSERT INTO integration_outbox (event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at) VALUES
('22222222-2222-3333-4444-555555555555','e2e-dock-001',1,10,'FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010',
 JSON_OBJECT('event_id','22222222-2222-3333-4444-555555555555','schema_version',1,'event_type','UPSERT',
  'correlation_id','e2e-dock-001','occurred_at','2026-12-17T09:00:00.000000','source_updated_at','2026-12-17T08:00:00',
  'data',JSON_OBJECT('id','e2e-dock-001','branch_id',1,'harbor_id',10,'route_id',1001,'ship_id',25,'dock_id',4,
   'dock_price',1250000.00,'ship_grt',850.50,'bea_call',1,'bea_sandar',425000.00,'bea_kepil',0,'gs_shift','1',
   'gs_regu','STALE','gs_rekap',NULL,'dock_time','2026-12-17T08:00:00','created_at','2026-12-17T07:00:00',
   'pend_hewan',NULL,'pend_curah',NULL,'pend_pos',NULL,'updated_at','2026-12-17T08:00:00','id_pkk',NULL,
   'approved_by_operator',NULL,'manifest_approved_at',NULL,'manifest_document_url',NULL,'approve_manifest',0,'tootlip',0)),
 'PENDING',NOW(),NOW());

-- C. event salah pelabuhan (harbor 11) dikirim ke queue pelabuhan 10 -> harus REJECTED
INSERT INTO integration_outbox (event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at) VALUES
('33333333-2222-3333-4444-555555555555','e2e-dock-011',1,11,'FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010',
 JSON_OBJECT('event_id','33333333-2222-3333-4444-555555555555','schema_version',1,'event_type','UPSERT',
  'correlation_id','e2e-dock-011','occurred_at','2026-12-17T11:00:00.000000','source_updated_at','2026-12-17T10:59:58',
  'data',JSON_OBJECT('id','e2e-dock-011','branch_id',1,'harbor_id',11,'route_id',1001,'ship_id',25,'dock_id',4,
   'dock_price',1250000.00,'ship_grt',850.50,'bea_call',1,'bea_sandar',425000.00,'bea_kepil',0,'gs_shift','1',
   'gs_regu','WRONGHARBOR','gs_rekap',NULL,'dock_time','2026-12-17T08:00:00','created_at','2026-12-17T07:00:00',
   'pend_hewan',NULL,'pend_curah',NULL,'pend_pos',NULL,'updated_at','2026-12-17T10:59:58','id_pkk',NULL,
   'approved_by_operator',NULL,'manifest_approved_at',NULL,'manifest_document_url',NULL,'approve_manifest',0,'tootlip',0)),
 'PENDING',NOW(),NOW());

-- D. data lebih baru -> harus APPLIED (gs_regu = NEWER)
INSERT INTO integration_outbox (event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at) VALUES
('44444444-2222-3333-4444-555555555555','e2e-dock-001',1,10,'FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010',
 JSON_OBJECT('event_id','44444444-2222-3333-4444-555555555555','schema_version',1,'event_type','UPSERT',
  'correlation_id','e2e-dock-001','occurred_at','2026-12-17T12:00:00.000000','source_updated_at','2026-12-17T11:59:58',
  'data',JSON_OBJECT('id','e2e-dock-001','branch_id',1,'harbor_id',10,'route_id',1001,'ship_id',25,'dock_id',4,
   'dock_price',1250000.00,'ship_grt',850.50,'bea_call',1,'bea_sandar',425000.00,'bea_kepil',0,'gs_shift','1',
   'gs_regu','NEWER','gs_rekap',NULL,'dock_time','2026-12-17T08:00:00','created_at','2026-12-17T07:00:00',
   'pend_hewan',NULL,'pend_curah',NULL,'pend_pos',NULL,'updated_at','2026-12-17T11:59:58','id_pkk',NULL,
   'approved_by_operator',NULL,'manifest_approved_at',NULL,'manifest_document_url',NULL,'approve_manifest',0,'tootlip',0)),
 'PENDING',NOW(),NOW());
