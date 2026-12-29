-- Audit entries can be added but not changed or removed (RFP 4.4(f)). Runs with every schema change and changes no entry.
-- The app's own login cannot switch this off: it does not own the tables (see permissions.sql). acms_owner and postgres still could.

CREATE OR REPLACE FUNCTION audit.refuse_change() RETURNS trigger LANGUAGE plpgsql AS
'begin raise exception ''Audit entries cannot be changed or removed''; end';

-- The database's clock is the only source of the time, whoever adds the entry.
CREATE OR REPLACE FUNCTION audit.set_time() RETURNS trigger LANGUAGE plpgsql AS
'begin new.occurred_at := clock_timestamp(); return new; end';

CREATE OR REPLACE TRIGGER no_change BEFORE UPDATE OR DELETE OR TRUNCATE ON audit.events
    FOR EACH STATEMENT EXECUTE FUNCTION audit.refuse_change();
CREATE OR REPLACE TRIGGER no_change BEFORE UPDATE OR DELETE OR TRUNCATE ON iam.auth_events
    FOR EACH STATEMENT EXECUTE FUNCTION audit.refuse_change();
CREATE OR REPLACE TRIGGER no_change BEFORE UPDATE OR DELETE OR TRUNCATE ON docs.document_access_events
    FOR EACH STATEMENT EXECUTE FUNCTION audit.refuse_change();
CREATE OR REPLACE TRIGGER set_time BEFORE INSERT ON audit.events FOR EACH ROW EXECUTE FUNCTION audit.set_time();
CREATE OR REPLACE TRIGGER set_time BEFORE INSERT ON iam.auth_events FOR EACH ROW EXECUTE FUNCTION audit.set_time();
CREATE OR REPLACE TRIGGER set_time BEFORE INSERT ON docs.document_access_events FOR EACH ROW EXECUTE FUNCTION audit.set_time();

-- Which entries came with the demo data. The entries themselves stay as they are. 198.51.100.x is an address range reserved for examples.
CREATE TABLE IF NOT EXISTS audit.demo_entries (entry_id uuid PRIMARY KEY);
-- Filled once, before the app has run on this database. Later the app could write an entry that looks like these.
INSERT INTO audit.demo_entries
SELECT id FROM (
SELECT audit_event_id id FROM audit.events WHERE reason = 'Authorized casework activity' AND after_data ? 'event_no' AND source_ip << '198.51.100.0/24'
UNION ALL
SELECT access_event_id FROM docs.document_access_events WHERE purpose = 'Casework review' AND source_ip << '198.51.100.0/24'
) seed WHERE NOT EXISTS (SELECT 1 FROM audit.demo_entries);
