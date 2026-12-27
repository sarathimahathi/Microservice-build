#!/bin/bash
set -eu
umask 077
admin() { /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/circle-admin.config; }
trap 'rm -f /tmp/circle-admin.config' EXIT
for i in {1..45}; do
  if admin config credentials --server http://keycloak:8080 --realm master --user "$ADMIN_USER" --password "$ADMIN_PASSWORD"; then break; fi
  sleep 3
done

# --import-realm skips an existing realm. Update only the theme and configured brokers.
realm=${CIRCLE_REALM:-circle}
admin update "realms/$realm" -s loginTheme=circleup

if [[ -z "$GOOGLE_CLIENT_ID" && -z "$GOOGLE_CLIENT_SECRET" ]]; then exit 0; fi
if [[ -z "$GOOGLE_CLIENT_ID" || -z "$GOOGLE_CLIENT_SECRET" ]]; then
  echo "Google sign-in needs both GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET." >&2
  exit 1
fi
target=(create identity-provider/instances)
if admin get identity-provider/instances/google -r "$realm" --fields alias >/dev/null 2>&1; then
  target=(update identity-provider/instances/google)
fi
admin "${target[@]}" -r "$realm" -s alias=google -s providerId=google \
  -s displayName=Google -s enabled=true -s trustEmail=false \
  -s firstBrokerLoginFlowAlias="first broker login" -s config.prompt=select_account \
  -s config.clientId="$GOOGLE_CLIENT_ID" -s config.clientSecret="$GOOGLE_CLIENT_SECRET" -s config.syncMode=IMPORT
