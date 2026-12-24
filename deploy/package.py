"""Create the server source bundle, excluding local credentials and user data."""
from io import BytesIO
import json
from pathlib import Path
import tarfile

root = Path(__file__).resolve().parents[1]
paths = [
    "deploy/compose.yaml", "deploy/Caddyfile", "deploy/init.sql", "deploy/prepare.py",
    "deploy/smoke.yaml", "docs/Deployment.md", "docs/Chat.md",
    "backend/.dockerignore", "backend/Dockerfile", "backend/api-gateway/config.yaml",
    "backend/api-gateway/apisix.yaml", "backend/identity/circle.json", "backend/chat/init.sh",
    "frontend/.dockerignore", "frontend/Dockerfile", "frontend/admin.html", "frontend/index.html",
    "frontend/package.json", "frontend/package-lock.json", "frontend/tsconfig.json", "frontend/vite.config.js",
    "frontend/public/app.webmanifest", "frontend/public/circle-192.png",
    "frontend/public/circle-512.png", "frontend/public/doodles.svg",
]
for service in ("group", "location", "chat"):
    paths.append(f"backend/{service}/pom.xml")
    paths.extend(f"backend/{service}/src/**/*.{ext}" for ext in ("java", "properties", "sql"))
paths.extend(f"frontend/src/**/*.{ext}" for ext in ("ts", "tsx", "css"))
output = root / "dist" / "CircleUp-server.tar.gz"
output.parent.mkdir(exist_ok=True)
with tarfile.open(output, "w:gz") as archive:
    for pattern in paths:
        files = sorted(root.glob(pattern))
        if not files and "*" not in pattern:
            raise FileNotFoundError(pattern)
        for source in files:
            if source.is_symlink() or not source.resolve().is_relative_to(root):
                raise ValueError(source)
            name = source.relative_to(root).as_posix()
            data = source.read_bytes()
            if name == "backend/identity/circle.json":
                realm = json.loads(data)
                realm["users"] = []
                realm["clients"] = [c for c in realm["clients"] if c["clientId"] == "circle-web"]
                data = json.dumps(realm, indent=2).encode()
            if source.suffix in (".sh",".sql"):
                data = data.replace(b"\r\n", b"\n")
            info = tarfile.TarInfo("circleup/" + name)
            info.size = len(data)
            info.mode = 0o755 if source.suffix == ".sh" else 0o644
            archive.addfile(info, BytesIO(data))
print(output)
