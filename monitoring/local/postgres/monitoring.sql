\getenv monitor_password WEASEL_MONITOR_DB_PASSWORD
-- Do not log the role password, even if this developer enabled statement logging.
SET log_statement = 'none';
SET log_min_duration_statement = -1;
SET log_min_duration_sample = -1;
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'weasel_monitor') THEN
        CREATE ROLE weasel_monitor LOGIN;
    END IF;
END $$;
ALTER ROLE weasel_monitor WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION
    NOBYPASSRLS
    CONNECTION LIMIT 10 PASSWORD :'monitor_password';
ALTER ROLE weasel_monitor SET default_transaction_read_only = on;
ALTER ROLE weasel_monitor SET statement_timeout = '10s';
GRANT pg_monitor TO weasel_monitor;
GRANT CONNECT ON DATABASE postgres TO weasel_monitor;
GRANT USAGE ON SCHEMA public TO weasel_monitor;
GRANT SELECT ON pg_stat_statements TO weasel_monitor;
