-- =============================================================================
-- CircleUp - Shared PostgreSQL Multi-Database Initialization Script
-- =============================================================================
-- Creates the isolated databases owned by each CircleUp microservice:
--   - expense_db (Expense Service)
--   - media_db   (Media Service)
--   - admin_db   (Admin Service)
--
-- IMPORTANT:
--   When mounted under PostgreSQL's /docker-entrypoint-initdb.d/, Docker executes
--   this script ONLY during the very first initialization of an empty data
--   directory/volume using POSTGRES_USER (exposed as PostgreSQL current_user).
--   If a persistent Postgres volume already exists, this script will NOT run
--   automatically and databases must be created manually without wiping data.
--
-- Idempotency:
--   PostgreSQL does not support "CREATE DATABASE IF NOT EXISTS" and forbids
--   CREATE DATABASE inside transaction/DO blocks. Using psql's "\gexec" safely
--   runs CREATE DATABASE only when missing, never drops or overwrites existing
--   databases, and contains no hardcoded passwords.
-- =============================================================================

SELECT format('CREATE DATABASE %I OWNER %I', 'expense_db', current_user)
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'expense_db')
\gexec

SELECT format('CREATE DATABASE %I OWNER %I', 'media_db', current_user)
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'media_db')
\gexec

SELECT format('CREATE DATABASE %I OWNER %I', 'admin_db', current_user)
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'admin_db')
\gexec
