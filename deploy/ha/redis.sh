#!/bin/sh
set -eu
umask 077
if [ "$1" = sentinel ]; then
  if [ ! -s /data/sentinel.conf ]; then
    cat > /data/sentinel.conf <<EOF
port 26379
bind 0.0.0.0
requirepass $REDIS_PASSWORD
sentinel announce-ip $NODE
sentinel monitor circle $CACHE_PRIMARY 6379 2
sentinel auth-pass circle $REDIS_PASSWORD
sentinel down-after-milliseconds circle 5000
sentinel failover-timeout circle 30000
sentinel parallel-syncs circle 1
EOF
  fi
  exec redis-server /data/sentinel.conf --sentinel
fi
if [ ! -s /data/redis.conf ]; then
  cat > /data/redis.conf <<EOF
bind 0.0.0.0
dir /data
appendonly yes
requirepass $REDIS_PASSWORD
masterauth $REDIS_PASSWORD
replica-announce-ip $NODE
min-replicas-to-write 1
min-replicas-max-lag 5
EOF
  if [ "$NODE" != "$CACHE_PRIMARY" ]; then echo "replicaof $CACHE_PRIMARY 6379" >> /data/redis.conf; fi
fi
exec redis-server /data/redis.conf
