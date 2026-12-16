#!/bin/sh
set -eu
psql --username postgres --dbname postgres -v ON_ERROR_STOP=1 \
  -v identity_password="$IDENTITY_DB_PASSWORD" -v group_password="$GROUP_DB_PASSWORD" \
  -v policy_password="$POLICY_DB_PASSWORD" -v location_password="$LOCATION_DB_PASSWORD" <<'SQL'
CREATE ROLE circleup_identity LOGIN PASSWORD :'identity_password';
CREATE ROLE circleup_group LOGIN PASSWORD :'group_password';
CREATE ROLE circleup_policy LOGIN PASSWORD :'policy_password';
CREATE ROLE circleup_location LOGIN PASSWORD :'location_password';
CREATE DATABASE circleup_identity OWNER circleup_identity;
CREATE DATABASE circleup_group OWNER circleup_group;
CREATE DATABASE circleup_policy OWNER circleup_policy;
CREATE DATABASE circleup_location OWNER circleup_location;
REVOKE CONNECT ON DATABASE circleup_identity, circleup_group, circleup_policy, circleup_location FROM PUBLIC;
SQL
