"""Prepare a separate Windows Docker Desktop demo from the production bundle."""
from pathlib import Path
import re
import shutil
import subprocess
import sys

here = Path(__file__).resolve().parent
root = here.parent
stage = root / ("dist/ngrok-check" if "--check" in sys.argv else "dist/ngrok")
deploy = stage / "circleup/deploy"
domain = sys.argv[1].lower().removeprefix("https://").rstrip("/") if len(sys.argv) >= 2 else ""
if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,62}\.(ngrok-free\.(app|dev)|ngrok\.(app|dev))", domain):
    sys.exit("Enter your assigned ngrok hostname without a path")

stage.mkdir(parents=True, exist_ok=True)
subprocess.run([sys.executable, here / "package.py"], check=True)
subprocess.run(["tar", "-xzf", root / "dist/LooPzyy-server.tar.gz", "-C", stage], check=True)
subprocess.run([sys.executable, deploy / "prepare.py", domain], check=True)

# Public TLS ends at ngrok. Only the local agent and loopback can reach HTTP.
caddy = (here / "Caddyfile").read_text().replace("{$DOMAIN} {", "http://{$DOMAIN} {", 1)
caddy = caddy.replace("header_up -X-Forwarded-Port", """header_up X-Forwarded-Port 443
            header_up X-Forwarded-Proto https
            header_up X-Forwarded-Host {$DOMAIN}""")
caddy = caddy.replace("header_up X-Real-IP", "header_up X-Forwarded-Proto https\n            header_up X-Real-IP")
compose = (here / "compose.yaml").read_text().replace('ports: ["80:80", "443:443"]',
                                                      'ports: ["127.0.0.1:18761:80"]')
# Reuse the local build outputs, never the development data or environment.
for service in ("groups", "location", "chat", "event-service", "notification-service",
                "expense-service", "media-service", "admin-service", "call-service"):
    head = f"\n  {service}:" + (" &chat" if service == "chat" else "") + "\n"
    assert compose.count(head) == 1, service
    image = "circleup-ngrok-calls:shared-links" if service == "call-service" else f"testwhatsappbuild-{service}:latest"
    if service == "chat":
        image = "circleup-ngrok-chat:device-delivery"
    compose = compose.replace(head, head + f"    image: {image}\n")
compose = compose.replace("    build: ../frontend", "    image: caddy:2-alpine")
assets = deploy.parent / "frontend/dist/.well-known"
assets.mkdir(parents=True, exist_ok=True)
shutil.copyfile(deploy / "generated/assetlinks.json", assets / "assetlinks.json")
compose = compose.replace("      - ./generated/assetlinks.json:/srv/.well-known/assetlinks.json:ro",
                          "      - ../frontend/dist:/srv:ro")
env = (deploy / ".env").read_text().splitlines()
if not (stage / "livekit.dpapi").is_file() and not all(any(line.startswith(key + "=") and line.split("=", 1)[1] for line in env)
           for key in ("LIVEKIT_URL", "LIVEKIT_API_KEY", "LIVEKIT_API_SECRET")):
    compose = compose[:compose.index("\n  calls-db:")] + compose[compose.index("\n  events-db:"):]
    compose = compose.replace("      call-service: {condition: service_healthy}\n", "")
    caddy = caddy.replace(" /api/calls/*", "").replace("    @api path", '    handle /api/calls/* {\n        respond "Calls unavailable" 503\n    }\n    @api path')
    print("Calls disabled until LiveKit is configured.")
compose = compose.replace("\nvolumes:\n", """
  tunnel:
    image: ngrok/ngrok:latest
    restart: "on-failure:5"
    profiles: [public]
    environment:
      NGROK_AUTHTOKEN: ${NGROK_AUTHTOKEN:-}
    command: ["http", "http://web:80", "--url=https://${DOMAIN}", "--inspect=false"]
    depends_on: [web]
volumes:
""")
(deploy / "Caddyfile").write_text(caddy)
(deploy / "compose.yaml").write_text(compose.replace("name: circleup-production", "name: circleup-ngrok"))
