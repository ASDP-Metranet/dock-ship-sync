-- Seed cloud: satu baris dock_ship + satu baris integration_outbox (PENDING)
INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
  gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip)
VALUES ('e2e-dock-001',1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A',
  '2026-12-17 08:00:00','2026-12-17 07:00:00','2026-12-17 10:29:58','PKK-E2E',0,0)
ON DUPLICATE KEY UPDATE gs_regu='A';

INSERT INTO integration_outbox
  (event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,created_at,next_attempt_at)
VALUES (
  '11111111-2222-3333-4444-555555555555',
  'e2e-dock-001',1,10,'FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010',
  JSON_OBJECT(
    'event_id','11111111-2222-3333-4444-555555555555',
    'schema_version',1,
    'event_type','UPSERT',
    'correlation_id','e2e-dock-001',
    'occurred_at','2026-12-17T10:30:00.000000',
    'source_updated_at','2026-12-17T10:29:58',
    'data',JSON_OBJECT(
      'id','e2e-dock-001','branch_id',1,'harbor_id',10,'route_id',1001,'ship_id',25,'dock_id',4,
      'dock_price',1250000.00,'ship_grt',850.50,'bea_call',1,'bea_sandar',425000.00,'bea_kepil',0,
      'gs_shift','1','gs_regu','A','gs_rekap',NULL,'dock_time','2026-12-17T08:00:00',
      'created_at','2026-12-17T07:00:00','pend_hewan',NULL,'pend_curah',NULL,'pend_pos',NULL,
      'updated_at','2026-12-17T10:29:58','id_pkk','PKK-E2E','approved_by_operator',NULL,
      'manifest_approved_at',NULL,'manifest_document_url',NULL,'approve_manifest',0,'tootlip',0
    )
  ),
  'PENDING',NOW(),NOW()
)
ON DUPLICATE KEY UPDATE status='PENDING',next_attempt_at=NOW(),published_at=NULL,processing_started_at=NULL,retry_count=0,last_error=NULL;
