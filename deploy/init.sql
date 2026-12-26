\getenv identity_pw IDENTITY_PASSWORD
\getenv groups_pw GROUPS_PASSWORD
\getenv location_pw LOCATION_PASSWORD
CREATE ROLE identity LOGIN PASSWORD :'identity_pw';
CREATE ROLE groups LOGIN PASSWORD :'groups_pw';
CREATE ROLE location LOGIN PASSWORD :'location_pw';
CREATE DATABASE identity OWNER identity;
CREATE DATABASE groups OWNER groups;
CREATE DATABASE location OWNER location;
REVOKE CONNECT ON DATABASE identity, groups, location FROM PUBLIC;
GRANT CONNECT ON DATABASE identity TO identity;
GRANT CONNECT ON DATABASE groups TO groups;
GRANT CONNECT ON DATABASE location TO location;
