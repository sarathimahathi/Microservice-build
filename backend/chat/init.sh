#!/bin/sh
set -eu
export PGHOST=${PGHOST:-postgres} PGUSER=postgres PGDATABASE=groups
for i in $(seq 1 120); do
  if [ "$(psql -Atc "select to_regclass('public.circles') is not null and exists(select from information_schema.columns where table_schema='public' and table_name='circles' and column_name='restricted')")" = t ]; then
    break
  fi
  sleep 2
done
psql -v ON_ERROR_STOP=1 <<'SQL'
\getenv password CHAT_PASSWORD
SELECT format('CREATE ROLE circle_chat LOGIN PASSWORD %L', :'password')
 WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname='circle_chat') \gexec
GRANT CONNECT ON DATABASE groups TO circle_chat;
CREATE SCHEMA IF NOT EXISTS chat AUTHORIZATION circle_chat;
GRANT USAGE ON SCHEMA public TO circle_chat;
GRANT SELECT (uid,name,blocked) ON public.profiles TO circle_chat;
GRANT SELECT (gid,uid) ON public.members TO circle_chat;
GRANT SELECT (id,disabled,owner,restricted) ON public.circles TO circle_chat;
GRANT SELECT ON public.group_messages TO circle_chat;
SQL
