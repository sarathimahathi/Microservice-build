# CircleUp failover deployment

The optional deploy/ha.yaml overlay creates a separate cluster for a **fresh** installation. The ordinary development stack and its pgAdmin port still use the existing PostgreSQL 16 volume. Never attach a PostgreSQL 16 data directory to PostgreSQL 17.

## Start

Use the server prerequisites in Deployment.md, a recent Docker Compose with !override support, and a private host. In deploy run the following, replacing the domain with your DNS name.

```sh
python3 prepare.py app.example.com
docker compose -p circleup-ha -f compose.yaml -f ha.yaml config --quiet
docker compose -p circleup-ha -f compose.yaml -f ha.yaml build dcs1
docker compose -p circleup-ha -f compose.yaml -f ha.yaml build groups location chat chat2 web
docker compose -p circleup-ha -f compose.yaml -f ha.yaml up -d --no-build
docker compose -p circleup-ha -f compose.yaml -f ha.yaml ps -a
```

Always use the same project name and files. Keep .env and backups protected. Redis uses 172.29.218.0/24 on an internal network. Set CACHE_PREFIX to a free private three-octet prefix before first startup if this conflicts. The persistent Redis and Sentinel configurations contain authentication settings. Changing .env alone does not rotate database or Redis credentials.

## Check the current leaders

From deploy on Linux use this convenience function.

```sh
ha() { docker compose -p circleup-ha -f compose.yaml -f ha.yaml "$@"; }
ha exec pg2 patronictl -c /etc/patroni.yml list
ha exec sentinel2 sh -c 'export REDISCLI_AUTH=$REDIS_PASSWORD; redis-cli -p 26379 sentinel ckquorum circle; redis-cli -p 26379 sentinel get-master-addr-by-name circle'
ha run --rm --no-deps db-init psql -d groups -c 'select pg_is_in_recovery(),current_database()'
```

PostgreSQL 17 uses three Patroni members and three etcd voters. JDBC and libpq try all members and require a writable primary. Strict synchronous mode requires one synchronous standby for commits. Expect writes to wait when no eligible synchronous standby is available. Only one member should be stopped at a time. Redis uses three nodes and three Sentinels with quorum two. Spring Chat and Location use Sentinel discovery. Redis replication is asynchronous. Recently acknowledged Redis data, including transient tickets and coordinates, can be lost. Socket clients may need to reconnect. PostgreSQL stores chat history.

In an isolated rehearsal, record the leaders, write a unique marker in a separate test schema and a Redis test key, then stop the actual primary with ha stop followed by its service name. Check promotion, prior values and new writes. Bring the old node back with ha start and wait for replication before another drill. Never run this against live users without a maintenance plan.

## Existing data and failure boundaries

For an existing installation, keep the old stack and backups intact. Rehearse logical dumps and restores of identity, groups and location, with owners and the circle_chat role preserved, into empty databases on a new cluster before starting the application services. Keep chat schema, device keys in browsers and the original web origin. A hostname change creates different browser storage. Pause writes for the final transfer, verify counts, permissions, login and encrypted history, and keep a rollback window. Redis ephemeral sessions should be re-established. No live data migration is automatic.

One Docker host protects against a stopped process or container only. It does not survive a host or availability-zone outage. For production fault isolation distribute each voting set over independent hosts or use managed services. The overlay assumes a trusted, isolated private network. Secure internal traffic and etcd with mutual TLS before spanning hosts. Backups, monitoring, fencing, capacity planning and failover drills remain necessary. The gateway, web, Kafka and app services also need separate redundancy planning.

References include [Patroni replication modes](https://patroni.readthedocs.io/en/latest/replication_modes.html) and [Redis Sentinel](https://redis.io/docs/latest/operate/oss_and_stack/management/sentinel/).
