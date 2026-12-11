-- Native notifications move from LelloStore's removed custom push API to UnifiedPush.
-- Subscriptions and queued messages of the old broker cannot be converted: devices enable
-- notifications again and register a Web Push endpoint (endpoint, p256dh, auth).
DROP TRIGGER IF EXISTS store_push_capacity;
DROP TRIGGER IF EXISTS store_push_report_insert;
DROP TRIGGER IF EXISTS store_push_report_update;
DROP TRIGGER IF EXISTS store_push_incident_insert;
DROP TRIGGER IF EXISTS store_push_incident_update;
DROP INDEX IF EXISTS store_push_pending;
DROP TABLE IF EXISTS store_push_outbox;
DROP TABLE IF EXISTS store_push_subscriptions;
CREATE TABLE store_push_subscriptions(id TEXT PRIMARY KEY, owner TEXT NOT NULL, session TEXT NOT NULL, endpoint TEXT NOT NULL UNIQUE, p256dh TEXT NOT NULL, auth TEXT NOT NULL, vapid TEXT NOT NULL, created INTEGER NOT NULL);
CREATE INDEX store_push_owner ON store_push_subscriptions(owner);
-- Times are Unix seconds. `topic` is the replacement key (incidents); the sender derives the
-- RFC 8030 Topic header from it. `ttl` bounds both local retries and the push service's queue.
CREATE TABLE store_push_outbox(id TEXT PRIMARY KEY, subscription_id TEXT NOT NULL REFERENCES store_push_subscriptions(id) ON DELETE CASCADE, body TEXT NOT NULL, topic TEXT, urgency TEXT NOT NULL, ttl INTEGER NOT NULL, at INTEGER NOT NULL, next_at INTEGER NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT 'pending');
CREATE INDEX store_push_pending ON store_push_outbox(status,next_at);
CREATE INDEX store_push_topic ON store_push_outbox(topic) WHERE status='pending';
CREATE TRIGGER store_push_capacity BEFORE INSERT ON store_push_outbox WHEN (SELECT count(*) FROM store_push_outbox WHERE status='pending')>=100000 BEGIN SELECT RAISE(ABORT,'notification outbox capacity'); END;
CREATE TRIGGER store_push_report_insert AFTER INSERT ON report_runs WHEN json_extract(NEW.body,'$.send')=1 AND NEW.status IN ('completed','partial','failed') BEGIN
INSERT OR IGNORE INTO store_push_outbox(id,subscription_id,body,topic,urgency,ttl,at,next_at)
SELECT 'report:'||NEW.id||':'||s.id,s.id,json_object('v',1,'type','report.completed','event','report:'||NEW.id,
'payload',json_object('run_id',NEW.id,'report_id',json_extract(NEW.body,'$.definition.id'),'status',NEW.status,
'severity',coalesce(json_extract(NEW.body,'$.content.severity'),'unknown'),'title',substr(coalesce(json_extract(NEW.body,'$.content.subject'),'Report finished'),1,160),
'summary',substr(coalesce(json_extract(NEW.body,'$.content.summary'),json_extract(NEW.body,'$.error'),''),1,2000))),NULL,'normal',604800,unixepoch(),unixepoch()
FROM store_push_subscriptions s; END;
CREATE TRIGGER store_push_report_update AFTER UPDATE ON report_runs WHEN json_extract(NEW.body,'$.send')=1 AND NEW.status IN ('completed','partial','failed') AND OLD.status NOT IN ('completed','partial','failed') BEGIN
INSERT OR IGNORE INTO store_push_outbox(id,subscription_id,body,topic,urgency,ttl,at,next_at)
SELECT 'report:'||NEW.id||':'||s.id,s.id,json_object('v',1,'type','report.completed','event','report:'||NEW.id,
'payload',json_object('run_id',NEW.id,'report_id',json_extract(NEW.body,'$.definition.id'),'status',NEW.status,
'severity',coalesce(json_extract(NEW.body,'$.content.severity'),'unknown'),'title',substr(coalesce(json_extract(NEW.body,'$.content.subject'),'Report finished'),1,160),
'summary',substr(coalesce(json_extract(NEW.body,'$.content.summary'),json_extract(NEW.body,'$.error'),''),1,2000))),NULL,'normal',604800,unixepoch(),unixepoch()
FROM store_push_subscriptions s; END;
CREATE TRIGGER store_push_incident_insert AFTER INSERT ON alert_entities WHEN NEW.kind='alert' BEGIN
UPDATE store_push_outbox SET status='superseded',body='{}'
WHERE status='pending' AND topic='incident:'||NEW.id AND id<>'incident:'||NEW.id||':'||json_extract(NEW.body,'$.occurrence')||':'||json_extract(NEW.body,'$.revision')||':'||subscription_id;
INSERT OR IGNORE INTO store_push_outbox(id,subscription_id,body,topic,urgency,ttl,at,next_at)
SELECT 'incident:'||NEW.id||':'||json_extract(NEW.body,'$.occurrence')||':'||json_extract(NEW.body,'$.revision')||':'||s.id,s.id,json_object('v',1,'type','incident.state','event','incident:'||NEW.id||':'||json_extract(NEW.body,'$.occurrence')||':'||json_extract(NEW.body,'$.revision'),
'payload',json_object('key',NEW.id,'occurrence',json_extract(NEW.body,'$.occurrence'),'revision',json_extract(NEW.body,'$.revision'),
'active',json(CASE WHEN json_extract(NEW.body,'$.active') THEN 'true' ELSE 'false' END),'stage',json_extract(NEW.body,'$.stage'),
'acknowledged',json(CASE WHEN json_extract(NEW.body,'$.acknowledgement') IS NULL THEN 'false' ELSE 'true' END),
'severity',json_extract(NEW.body,'$.severity'),'title',substr(NEW.id,1,160),'summary',substr(coalesce(json_extract(NEW.body,'$.message'),''),1,2000))),'incident:'||NEW.id,'high',86400,unixepoch(),unixepoch()
FROM store_push_subscriptions s; END;
CREATE TRIGGER store_push_incident_update AFTER UPDATE ON alert_entities WHEN NEW.kind='alert' AND (json_extract(NEW.body,'$.occurrence')<>json_extract(OLD.body,'$.occurrence') OR json_extract(NEW.body,'$.revision')<>json_extract(OLD.body,'$.revision')) BEGIN
UPDATE store_push_outbox SET status='superseded',body='{}'
WHERE status='pending' AND topic='incident:'||NEW.id AND id<>'incident:'||NEW.id||':'||json_extract(NEW.body,'$.occurrence')||':'||json_extract(NEW.body,'$.revision')||':'||subscription_id;
INSERT OR IGNORE INTO store_push_outbox(id,subscription_id,body,topic,urgency,ttl,at,next_at)
SELECT 'incident:'||NEW.id||':'||json_extract(NEW.body,'$.occurrence')||':'||json_extract(NEW.body,'$.revision')||':'||s.id,s.id,json_object('v',1,'type','incident.state','event','incident:'||NEW.id||':'||json_extract(NEW.body,'$.occurrence')||':'||json_extract(NEW.body,'$.revision'),
'payload',json_object('key',NEW.id,'occurrence',json_extract(NEW.body,'$.occurrence'),'revision',json_extract(NEW.body,'$.revision'),
'active',json(CASE WHEN json_extract(NEW.body,'$.active') THEN 'true' ELSE 'false' END),'stage',json_extract(NEW.body,'$.stage'),
'acknowledged',json(CASE WHEN json_extract(NEW.body,'$.acknowledgement') IS NULL THEN 'false' ELSE 'true' END),
'severity',json_extract(NEW.body,'$.severity'),'title',substr(NEW.id,1,160),'summary',substr(coalesce(json_extract(NEW.body,'$.message'),''),1,2000))),'incident:'||NEW.id,'high',86400,unixepoch(),unixepoch()
FROM store_push_subscriptions s; END;
PRAGMA user_version=24;
