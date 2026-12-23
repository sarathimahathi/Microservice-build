#!/bin/bash
set -eu
admin() { /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/admin.config; }
trap 'rm -f /tmp/admin.config' EXIT
for i in {1..45}; do
  if admin config credentials --server http://keycloak:8080 --realm master --user localadmin --password "$ADMIN_PASSWORD"; then break; fi
  sleep 3
done
admin get roles/circle-member -r circle >/dev/null || admin create roles -r circle -s name=circle-member
admin add-roles -r circle --rname default-roles-circle --rolename circle-member
# Imported demo users originally had explicit empty role lists.
for user in asha ravi manager; do
  admin add-roles -r circle --uusername "$user" --rolename circle-member
done
