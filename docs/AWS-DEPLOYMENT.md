# CircleUp: deployment and recovery guide (AWS staging)

## Setup

| Item | Value |
|---|---|
| Site | https://circleup-t3.duckdns.org |
| Server | AWS EC2 `circleup-server`, Mumbai, m7i-flex.large (8 GB), Ubuntu |
| Address | Elastic IP 65.2.117.14 |
| Code on server | `~/Microservice-build`, branch `main` |
| Open ports | 80 and 443 to everyone; 22 only when needed |
| Secrets | `server-deploy/secrets.env` on the server only. Never commit it. |

Parts: Caddy (website and HTTPS), APISIX (gateway), Keycloak (login), groups, location and chat services, PostgreSQL, Redis, Kafka.
Calls, events and notifications are not part of this deployment.

In the commands below, `DC` means:

    docker compose -f compose.yaml -f server-deploy/compose.server.yaml

Always use both files. Plain `docker compose` ignores the server passwords and HTTPS.

## Deploy

Log in: `ssh -i circleup-key.pem ubuntu@65.2.117.14`

Manual:

    cd ~/Microservice-build
    git checkout main
    git pull
    bash ~/setup-https.sh circleup-t3.duckdns.org

Automatic (after `.github/workflows/deploy.yml` is merged into `main`): each push to `main` is build-checked and then deployed.
It needs the Actions secrets `SERVER_HOST`, `SERVER_SSH_KEY`, `SERVER_HOST_KEY`, a running server and port 22 reachable by GitHub.

A new service is not deployed until it is added to `compose.yaml` and to the setup script.

## Check

    DC ps
    DC logs --tail 50 <service>

Then log in, create a group and send a chat message.

## Restart

    DC restart <service>
    DC up -d

Stopping the EC2 instance keeps the data. Terminating it deletes the data.

## Back up

    DC exec -T postgres pg_dumpall -U postgres --clean --if-exists > ~/backup-$(date +%F).sql

Copy it off the server with `scp`. It contains user data: keep it private.
Redis data (live location) is not included.

## Restore (not yet tested)

Restoring replaces current data. Take a fresh backup first.

    DC stop web gateway groups location chat chat2 keycloak
    DC exec -T postgres psql -U postgres -d postgres < ~/backup-YYYY-MM-DD.sql
    DC up -d

Messages saying the `postgres` role cannot be dropped or already exists are expected. Check other errors.

## Roll back a bad release (not yet tested)

    cd ~/Microservice-build
    git log --oneline -10
    git checkout <last good commit>
    bash ~/setup-https.sh circleup-t3.duckdns.org

Database changes made by the newer version are not undone. If the old version fails, restore a backup.
Then revert the bad change on `main`, or the next deployment brings it back.

## After the demo

Terminate the instance, release the Elastic IP, set SSH back to closed or My IP, and delete the three Actions secrets.
