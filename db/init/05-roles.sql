-- Two logins besides postgres. acms_owner owns the tables and runs schema changes. acms_app runs the app and owns nothing.
-- A new database runs this by itself. For an existing one, see "Database users" in README.md. It is safe to run again: it also sets
-- the passwords to the ones in .env. No table content is changed.
\set ON_ERROR_STOP on
\getenv owner_password DB_OWNER_PASSWORD
\getenv app_password DB_APP_PASSWORD
SELECT 'CREATE ROLE acms_owner' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'acms_owner') \gexec
SELECT 'CREATE ROLE acms_app' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'acms_app') \gexec
ALTER ROLE acms_owner LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'owner_password';
ALTER ROLE acms_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'app_password';

BEGIN;
SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC', current_database()) \gexec
SELECT format('GRANT CONNECT ON DATABASE %I TO acms_owner, acms_app', current_database()) \gexec
SELECT format('GRANT CREATE ON DATABASE %I TO acms_owner', current_database()) \gexec

-- Everything in the application's schemas, except what belongs to an extension
SELECT format('ALTER SCHEMA %I OWNER TO acms_owner', nspname) FROM pg_namespace
WHERE nspname IN ('ref', 'org', 'iam', 'casework', 'workflow', 'docs', 'ai', 'reporting', 'integration', 'audit') \gexec
SELECT format('ALTER TABLE %I.%I OWNER TO acms_owner', n.nspname, c.relname)
FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE c.relkind IN ('r', 'p') AND n.nspname IN ('public', 'ref', 'org', 'iam', 'casework', 'workflow', 'docs', 'ai', 'reporting', 'integration', 'audit')
  AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass AND d.objid = c.oid AND d.deptype = 'e') \gexec
SELECT format('ALTER FUNCTION %s OWNER TO acms_owner', p.oid::regprocedure)
FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname IN ('ref', 'org', 'iam', 'casework', 'workflow', 'docs', 'ai', 'reporting', 'integration', 'audit') \gexec
COMMIT;
