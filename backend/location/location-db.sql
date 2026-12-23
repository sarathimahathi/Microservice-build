-- Run on every Compose start, including on an existing PostgreSQL volume.
SELECT 'CREATE ROLE location LOGIN PASSWORD ''local-location'''
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='location') \gexec
SELECT 'CREATE DATABASE location OWNER location'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='location') \gexec
REVOKE CONNECT ON DATABASE location FROM PUBLIC;
GRANT CONNECT ON DATABASE location TO location;
