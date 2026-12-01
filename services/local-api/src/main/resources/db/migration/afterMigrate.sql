-- Flyway executes this callback as the migrator after a successful migrate operation.
-- Runtime can read migration status, but must never mutate Flyway's history.
DO $callback$
DECLARE
    runtime_role_name TEXT := '${runtimeRole}';
BEGIN
    IF to_regclass('public.flyway_schema_history') IS NOT NULL
       AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = runtime_role_name) THEN
        EXECUTE format(
            'REVOKE INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER ON TABLE public.flyway_schema_history FROM %I',
            runtime_role_name
        );
        EXECUTE format(
            'GRANT SELECT ON TABLE public.flyway_schema_history TO %I',
            runtime_role_name
        );
    END IF;
END
$callback$;
