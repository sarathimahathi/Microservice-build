#!/bin/bash
# Run on the server from inside the Microservice-build folder:  bash ~/setup-https.sh circleup-t3.duckdns.org
set -euo pipefail
DOMAIN="${1:?Give your domain, e.g. bash setup-https.sh name.duckdns.org}"
[ -f compose.yaml ] || { echo "Run this inside the Microservice-build folder"; exit 1; }
# never create fresh passwords while the old ones are still in deploy/
if [ -f deploy/secrets.env ] && [ ! -f server-deploy/secrets.env ]; then echo "Move your old files first (see instructions)"; exit 1; fi
mkdir -p server-deploy
umask 077
# Passwords are created once and kept only on this server.
if [ ! -f server-deploy/secrets.env ]; then
  for n in PG KC IDENTITY GROUPS LOCATION; do echo "${n}_PW=$(openssl rand -hex 16)"; done > server-deploy/secrets.env
  echo "DEMO_PW=Cu-$(openssl rand -hex 6)" >> server-deploy/secrets.env
fi
# added later: create any password that an older secrets file does not have yet
grep -q '^CHAT_PW=' server-deploy/secrets.env || echo "CHAT_PW=$(openssl rand -hex 16)" >> server-deploy/secrets.env
. server-deploy/secrets.env
BASE="https://$DOMAIN"

sed "s/'local-identity'/'$IDENTITY_PW'/" backend/identity/init.sql > server-deploy/init.sql
sed "s/''local-groups''/''$GROUPS_PW''/" backend/group/group-db.sql > server-deploy/group-db.sql
sed "s/''local-location''/''$LOCATION_PW''/" backend/location/location-db.sql > server-deploy/location-db.sql
sed -e "s/CircleDemo47!/$DEMO_PW/g" -e "s#http://localhost:5173#$BASE#g" backend/identity/circle.json > server-deploy/circle.json
# containers run as other users and must be able to read these
chmod 644 server-deploy/init.sql server-deploy/group-db.sql server-deploy/location-db.sql server-deploy/circle.json

cat > server-deploy/web.Dockerfile <<'DOCKER'
FROM node:22-alpine AS build
WORKDIR /app
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
RUN sed -i 's#"http://localhost:8180"#window.location.origin#' src/api.ts && grep -q 'window.location.origin' src/api.ts && npm run build
FROM caddy:2-alpine
COPY --from=build /app/dist /srv
DOCKER

cat > server-deploy/Caddyfile <<CADDY
$DOMAIN {
    handle /realms/circle/* {
        reverse_proxy keycloak:8080
    }
    handle /resources/* {
        reverse_proxy keycloak:8080
    }
    handle /api/* {
        reverse_proxy gateway:9080
    }
    handle /ws/* {
        # the location service only accepts its local origin (hardcoded in LocationSocket.java)
        reverse_proxy gateway:9080 {
            header_up Origin http://localhost:5173
        }
    }
    handle {
        root * /srv
        file_server
    }
}
CADDY

cat > server-deploy/compose.server.yaml <<YAML
services:
  postgres:
    environment: {POSTGRES_PASSWORD: "$PG_PW"}
    volumes: ["./server-deploy/init.sql:/docker-entrypoint-initdb.d/init.sql:ro"]
    restart: unless-stopped
  redis: {restart: unless-stopped}
  kafka: {restart: unless-stopped}
  keycloak:
    environment:
      KC_BOOTSTRAP_ADMIN_PASSWORD: "$KC_PW"
      KC_DB_PASSWORD: "$IDENTITY_PW"
      KC_HOSTNAME: "$BASE"
      KC_PROXY_HEADERS: xforwarded
    volumes: ["./server-deploy/circle.json:/opt/keycloak/data/import/circle.json:ro"]
    restart: unless-stopped
  roles:
    environment: {ADMIN_PASSWORD: "$KC_PW"}
  group-db:
    environment: {PGPASSWORD: "$PG_PW"}
    volumes: ["./server-deploy/group-db.sql:/group.sql:ro"]
  location-db:
    environment: {PGPASSWORD: "$PG_PW"}
    volumes: ["./server-deploy/location-db.sql:/location.sql:ro"]
  groups:
    environment:
      DB_PASSWORD: "$GROUPS_PW"
      SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI: "$BASE/realms/circle"
    restart: unless-stopped
  location:
    environment:
      DB_PASSWORD: "$LOCATION_PW"
      SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI: "$BASE/realms/circle"
    restart: unless-stopped
  chat-db:
    environment: {PGPASSWORD: "$PG_PW", CHAT_PASSWORD: "$CHAT_PW"}
  chat:
    environment:
      DB_PASSWORD: "$CHAT_PW"
      SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI: "$BASE/realms/circle"
  chat2:
    environment:
      DB_PASSWORD: "$CHAT_PW"
      SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI: "$BASE/realms/circle"
    restart: unless-stopped
  gateway: {restart: unless-stopped}
  web:
    build: {context: ., dockerfile: server-deploy/web.Dockerfile}
    ports: ["80:80", "443:443"]
    volumes: ["./server-deploy/Caddyfile:/etc/caddy/Caddyfile:ro", "caddy:/data"]
    depends_on: [gateway, keycloak]
    restart: unless-stopped
volumes:
  caddy:
YAML

C="docker compose -f compose.yaml -f server-deploy/compose.server.yaml"
$C config --quiet
if [ "${CHECK_ONLY:-}" = 1 ]; then exit 0; fi
# First run only: wipe the test data so the new passwords take effect.
if [ ! -f server-deploy/.initialised ]; then $C down -v; fi
$C up -d --build
touch server-deploy/.initialised
echo
echo "Open:  $BASE"
echo "Users: asha, ravi, manager   Password: $DEMO_PW"
