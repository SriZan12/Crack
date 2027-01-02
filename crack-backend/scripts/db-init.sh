#!/bin/sh
# Dedicated Crack database only. Also upgrades existing Phase 07 volumes.
set -eu
psql -X -v ON_ERROR_STOP=1 --single-transaction -f - <<'SQL'
\getenv app_password CRACK_APP_PASSWORD
\getenv migrator_password CRACK_MIGRATOR_PASSWORD
SELECT 'CREATE ROLE crack_migrator' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'crack_migrator') \gexec
SELECT 'CREATE ROLE crack_app' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'crack_app') \gexec
ALTER ROLE crack_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'migrator_password';
ALTER ROLE crack_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
ALTER ROLE crack_app SET statement_timeout = '10s';
ALTER ROLE crack_app SET lock_timeout = '3s';
ALTER ROLE crack_app SET idle_in_transaction_session_timeout = '30s';
REVOKE ALL ON DATABASE :"DBNAME" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"DBNAME" TO crack_migrator, crack_app;
REVOKE CREATE ON SCHEMA public FROM PUBLIC, crack_app;
GRANT USAGE, CREATE ON SCHEMA public TO crack_migrator;
GRANT USAGE ON SCHEMA public TO crack_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM crack_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON SEQUENCES FROM crack_app;

-- Transfer only the old application schema, never the cluster's system objects.
SELECT format('ALTER TABLE public.%I OWNER TO crack_migrator', tablename)
FROM pg_tables WHERE schemaname = 'public' AND tableowner = 'crack_owner'
AND tablename ~ '^(accounts|conversations|safety|django|auth)_' \gexec
SELECT format('ALTER FUNCTION public.%I() OWNER TO crack_migrator', p.proname)
FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public' AND p.proowner = 'crack_owner'::regrole AND p.pronargs = 0
AND p.proname IN ('protect_conversation', 'count_accepted_dish', 'revoke_member_devices') \gexec
SQL
