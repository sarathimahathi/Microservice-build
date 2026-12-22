-- Run on every Compose start, including on an existing PostgreSQL volume.
SELECT 'CREATE ROLE groups LOGIN PASSWORD ''local-groups'''
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='groups') \gexec
SELECT 'CREATE DATABASE groups OWNER groups'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='groups') \gexec
REVOKE CONNECT ON DATABASE groups FROM PUBLIC;
GRANT CONNECT ON DATABASE groups TO groups;
