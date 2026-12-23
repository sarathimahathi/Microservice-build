#!/bin/sh
set -eu
mkdir -p /var/lib/postgresql/data
chown postgres:postgres /var/lib/postgresql/data
if [ "$1" = etcd ]; then
  exec gosu postgres etcd --name "$NODE" --data-dir /var/lib/postgresql/data/etcd \
    --initial-cluster "dcs1=http://dcs1:2380,dcs2=http://dcs2:2380,dcs3=http://dcs3:2380" \
    --listen-peer-urls http://0.0.0.0:2380 --initial-advertise-peer-urls "http://$NODE:2380" \
    --listen-client-urls http://0.0.0.0:2379 --advertise-client-urls "http://$NODE:2379"
fi
export PATRONI_NAME=$NODE PATRONI_POSTGRESQL_CONNECT_ADDRESS="$NODE:5432" PATRONI_RESTAPI_CONNECT_ADDRESS="$NODE:8008"
exec gosu postgres /usr/bin/patroni /etc/patroni.yml
