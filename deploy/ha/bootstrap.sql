\getenv password IDENTITY_PASSWORD
SELECT format('CREATE ROLE identity LOGIN PASSWORD %L', :'password')
 WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='identity') \gexec
SELECT 'CREATE DATABASE identity OWNER identity' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='identity') \gexec
REVOKE CONNECT ON DATABASE identity FROM PUBLIC;
GRANT CONNECT ON DATABASE identity TO identity;
\getenv password GROUPS_PASSWORD
SELECT format('CREATE ROLE groups LOGIN PASSWORD %L', :'password')
 WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='groups') \gexec
SELECT 'CREATE DATABASE groups OWNER groups' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='groups') \gexec
REVOKE CONNECT ON DATABASE groups FROM PUBLIC;
GRANT CONNECT ON DATABASE groups TO groups;
\getenv password LOCATION_PASSWORD
SELECT format('CREATE ROLE location LOGIN PASSWORD %L', :'password')
 WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='location') \gexec
SELECT 'CREATE DATABASE location OWNER location' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname='location') \gexec
REVOKE CONNECT ON DATABASE location FROM PUBLIC;
GRANT CONNECT ON DATABASE location TO location;
