# Apache APISIX API Gateway (Standalone Mode)

CircleUp runs Apache APISIX `3.11.0-debian` in YAML-backed standalone data-plane mode (`deployment.role: data_plane`, `config_provider: yaml`) with no `etcd` dependency.

## Configuration Files
- `infra/apisix/config.yaml` — APISIX listener (`9080`), `radixtree_uri_with_parameter` router, Control API (`127.0.0.1:9090`), and sanitized JSON access logging.
- `infra/apisix/apisix.yaml` — Declarative upstreams (`expense-service:8081`, `media-service:8082`, `admin-service:8083`), CORS policy for local frontend origins (`localhost:5173`, `localhost:3000`), `X-Correlation-Id` propagation, untrusted identity header removal, `/gateway/health` readiness route, and API routes.

## Start and Inspect Commands
```powershell
# Validate Docker Compose configuration
docker compose config -q

# Start APISIX without restarting running backend or infra containers
docker compose up -d --no-deps apisix

# Check gateway readiness (default port 9080, or your APISIX_GATEWAY_PORT override)
curl.exe -i http://127.0.0.1:9080/gateway/health

# Inspect loaded routes via internal Control API inside container
docker exec circleup-local-apisix-1 bash -c 'exec 3<>/dev/tcp/127.0.0.1/9090 && printf "GET /v1/routes HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3 && cat <&3'

# View structured gateway access logs
docker compose logs --tail=50 apisix
```

## Security Notes
- APISIX preserves `Authorization: Bearer <jwt>`, `Idempotency-Key`, and `X-Correlation-Id` headers; each backend validates JWT signatures, roles, and group membership directly.
- Untrusted client headers (`X-User-Id`, `X-User-Roles`, `X-User-Role`, `X-Actor-Id`, `X-Forwarded-User`) are stripped before forwarding upstream.
- Backend `/actuator/**` and `/v3/api-docs/**` / `/swagger-ui/**` paths are intentionally not exposed through APISIX.
