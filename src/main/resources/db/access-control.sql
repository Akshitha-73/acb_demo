-- Audit entries can be added but not changed or removed (RFP 4.4(c)). Runs at every start and changes no data.
-- This stops the app and ordinary mistakes. The database owner can still remove the triggers, so production needs a restricted login for the app.

CREATE OR REPLACE FUNCTION audit.refuse_change() RETURNS trigger LANGUAGE plpgsql AS
'begin raise exception ''Audit entries cannot be changed or removed''; end';

CREATE OR REPLACE TRIGGER no_change BEFORE UPDATE OR DELETE OR TRUNCATE ON audit.events
    FOR EACH STATEMENT EXECUTE FUNCTION audit.refuse_change();
CREATE OR REPLACE TRIGGER no_change BEFORE UPDATE OR DELETE OR TRUNCATE ON iam.auth_events
    FOR EACH STATEMENT EXECUTE FUNCTION audit.refuse_change();
