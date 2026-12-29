"""Generate production-only inputs. Run once per server, then again after route updates."""
import json
import os
from pathlib import Path
import re
import secrets
import sys

base = Path(__file__).resolve().parent
backend = base.parent / "backend"
domain = sys.argv[1].lower() if len(sys.argv) == 2 else ""
if len(domain) > 253 or not re.fullmatch(r"(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}", domain):
    sys.exit("Usage: python3 prepare.py app.example.com")
env = base / ".env"
if env.exists():
    if "DOMAIN=" + domain not in env.read_text().splitlines():
        sys.exit("Existing deployment has a different domain. Review its realm and database first.")
    if not any(s.startswith("CHAT_PASSWORD=") for s in env.read_text().splitlines()):
        with env.open("a") as out:
            print("\nCHAT_PASSWORD=" + secrets.token_hex(32), file=out)
else:
    with open(os.open(env, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600), "w") as out:
        print("DOMAIN=" + domain, file=out)
        for key in ("POSTGRES", "IDENTITY", "GROUPS", "LOCATION", "CHAT", "ADMIN"):
            print(key + "_PASSWORD=" + secrets.token_hex(32), file=out)

with env.open("a") as out:
    existing = env.read_text().splitlines()
    for key in ("PUSH_PASSWORD", "CALLS_PASSWORD", "EVENTS_PASSWORD", "NOTIFICATIONS_PASSWORD", "REPLICATION_PASSWORD", "PATRONI_PASSWORD", "REDIS_PASSWORD",
                "MINIO_ACCESS_KEY", "MINIO_SECRET_KEY", "GRPC_INTERNAL_SHARED_SECRET", "EXPENSE_DB_PASSWORD", "MEDIA_DB_PASSWORD", "ADMIN_DB_PASSWORD"):
        if not any(line.startswith(key + "=") for line in existing):
            print("\n" + key + "=" + secrets.token_hex(10 if key == "MINIO_ACCESS_KEY" else 32), file=out)

origin = "https://" + domain
# An optional, exact frontend origin for a separate Vercel deployment.
frontend = next((line.split("=",1)[1].strip() for line in env.read_text().splitlines()
                 if line.startswith("FRONTEND_ORIGIN=")), "")
if frontend and not re.fullmatch(r"https://(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}", frontend):
    sys.exit("FRONTEND_ORIGIN must be a single HTTPS origin without a trailing slash")
origins = [origin] + ([frontend] if frontend and frontend != origin else [])
generated = base / "generated"
generated.mkdir(exist_ok=True)
links = generated / "assetlinks.json"
fingerprint = os.environ.get("CIRCLE_ANDROID_CERT_SHA256", "").strip().upper()
if fingerprint:
    if not re.fullmatch(r"(?:[0-9A-F]{2}:){31}[0-9A-F]{2}", fingerprint):
        sys.exit("Expected the colon-separated SHA-256 fingerprint of the Android app signing certificate")
    links.write_text(json.dumps([{
        "relation": ["delegate_permission/common.get_login_creds"],
        "target": {"namespace": "android_app", "package_name": "dev.circle.groups",
                   "sha256_cert_fingerprints": [fingerprint]},
    }], indent=2), encoding="utf8")
elif not links.exists():
    links.write_text("[]", encoding="utf8")
realm = json.loads((backend / "identity/circle.json").read_text())
web = next(c for c in realm["clients"] if c["clientId"] == "circle-web")
web.update(redirectUris=[site + "/*" for site in origins], webOrigins=origins)
web["attributes"]["post.logout.redirect.uris"] = "##".join(site + "/" for site in origins)
realm.update(users=[], clients=[web], sslRequired="external", bruteForceProtected=True,
             passwordPolicy="length(12)", defaultRoles=["circle-member"])
(generated / "circle-realm.json").write_text(json.dumps(realm, indent=2), encoding="utf8")

routes = (backend / "api-gateway/apisix.yaml").read_text()
routes = routes.replace("http://localhost:5173,http://localhost:9080", ",".join(origins))
routes = routes.replace("key: remote_addr", "key: http_x_real_ip")
if "http://localhost" in routes:
    sys.exit("Review new local-only gateway routes")
(generated / "apisix.yaml").write_text(routes, encoding="utf8")
print("Prepared", origin, "without demo accounts.")
