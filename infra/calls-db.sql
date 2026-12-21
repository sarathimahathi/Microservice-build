-- Run on every Compose start, including on an existing PostgreSQL volume.
SELECT 'CREATE ROLE calls LOGIN PASSWORD ''local-calls'''
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='calls') \gexec
SELECT 'CREATE DATABASE calls OWNER calls'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='calls') \gexec
REVOKE CONNECT ON DATABASE calls FROM PUBLIC;
GRANT CONNECT ON DATABASE calls TO calls;
