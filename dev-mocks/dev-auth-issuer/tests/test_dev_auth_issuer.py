import json
import os
import sys
import unittest
from pathlib import Path

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import load_pem_public_key
from fastapi.testclient import TestClient

SERVICE_ROOT = Path(__file__).resolve().parents[1]
if str(SERVICE_ROOT) not in sys.path:
    sys.path.insert(0, str(SERVICE_ROOT))

os.environ["DEV_AUTH_DISABLE_AUTO_CREATE"] = "true"

from app import create_app  # noqa: E402


class DevAuthIssuerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        cls.public_key = cls.private_key.public_key()
        cls.app = create_app(
            private_key=cls.private_key,
            ttl_seconds=180,
            issuer="http://localhost:8180/realms/circle",
            audience="circle-api",
            rate_limit_max_requests=20,
        )
        cls.client = TestClient(cls.app)

    def _assert_valid_issued_token(
        self,
        user_id: str,
        persona: str,
        expected_roles: list[str],
        *,
        client: TestClient | None = None,
        issuer: str | None = "http://localhost:8180/realms/circle",
        audience: str | None = "circle-api",
    ) -> None:
        target_client = client or self.client
        resp = target_client.post(
            "/api/v1/dev-auth/token",
            json={"userId": user_id, "persona": persona},
        )
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.headers.get("cache-control"), "no-store")
        body = resp.json()
        self.assertEqual(body["tokenType"], "Bearer")
        self.assertEqual(body["user"], {"sub": user_id, "roles": expected_roles})

        raw_text = json.dumps(body)
        self.assertNotIn("PRIVATE KEY", raw_text)

        claims = jwt.decode(
            body["accessToken"],
            key=self.public_key,
            algorithms=["RS256"],
            issuer=issuer,
            audience=audience,
            options={
                "require": ["sub", "iat", "nbf", "exp", "jti"],
                "verify_iss": bool(issuer),
                "verify_aud": bool(audience),
            },
        )
        self.assertEqual(claims["sub"], user_id)
        self.assertEqual(claims["roles"], expected_roles)

    def test_circle_member_and_circle_admin_persona_issuance(self) -> None:
        self._assert_valid_issued_token("dev-user-alice", "USER", ["circle-member"])
        self._assert_valid_issued_token("dev-user-bob", "circle-member", ["circle-member"])
        self._assert_valid_issued_token("dev-user-alice", "ADMIN", ["circle-member", "circle-admin"])
        self._assert_valid_issued_token("dev-user-carol", "circle-admin", ["circle-member", "circle-admin"])
        self._assert_valid_issued_token("dev-user-outsider", "USER", ["circle-member"])
        self._assert_valid_issued_token("dev-user-unregistered", "USER", ["circle-member"])

    def test_defaults_audience_to_circle_api(self) -> None:
        default_app = create_app(private_key=self.private_key, ttl_seconds=120)
        default_client = TestClient(default_app)
        self._assert_valid_issued_token(
            "dev-user-alice",
            "ADMIN",
            ["circle-member", "circle-admin"],
            client=default_client,
            issuer=None,
            audience="circle-api",
        )

    def test_rejects_unknown_persona_unknown_user_and_invalid_combinations(self) -> None:
        unknown_persona = self.client.post(
            "/api/v1/dev-auth/token",
            json={"userId": "dev-user-alice", "persona": "SUPERADMIN"},
        )
        self.assertEqual(unknown_persona.status_code, 400)

        legacy_moderator = self.client.post(
            "/api/v1/dev-auth/token",
            json={"userId": "dev-user-alice", "persona": "MODERATOR"},
        )
        self.assertEqual(legacy_moderator.status_code, 400)

        unknown_user = self.client.post(
            "/api/v1/dev-auth/token",
            json={"userId": "arbitrary-hacker", "persona": "ADMIN"},
        )
        self.assertEqual(unknown_user.status_code, 400)

        invalid_combo = self.client.post(
            "/api/v1/dev-auth/token",
            json={"userId": "dev-user-outsider", "persona": "ADMIN"},
        )
        self.assertEqual(invalid_combo.status_code, 400)

        bob_admin = self.client.post(
            "/api/v1/dev-auth/token",
            json={"userId": "dev-user-bob", "persona": "ADMIN"},
        )
        self.assertEqual(bob_admin.status_code, 400)

        extra_claims = self.client.post(
            "/api/v1/dev-auth/token",
            json={"userId": "dev-user-alice", "persona": "USER", "roles": ["circle-admin"]},
        )
        self.assertEqual(extra_claims.status_code, 422)

    def test_rate_limiting_returns_429_when_exhausted(self) -> None:
        tight_app = create_app(private_key=self.private_key, ttl_seconds=120, rate_limit_max_requests=2)
        tight_client = TestClient(tight_app)
        self.assertEqual(
            tight_client.post("/api/v1/dev-auth/token", json={"userId": "dev-user-alice", "persona": "USER"}).status_code,
            200,
        )
        self.assertEqual(
            tight_client.post("/api/v1/dev-auth/token", json={"userId": "dev-user-alice", "persona": "USER"}).status_code,
            200,
        )
        third = tight_client.post("/api/v1/dev-auth/token", json={"userId": "dev-user-alice", "persona": "USER"})
        self.assertEqual(third.status_code, 429)

    def test_existing_dev_keypair_verification_when_mounted(self) -> None:
        mounted_private = Path(os.environ.get("DEV_AUTH_TEST_PRIVATE_KEY", "/keys/jwt-private.pem"))
        mounted_public = Path(os.environ.get("DEV_AUTH_TEST_PUBLIC_KEY", "/keys/jwt-public.pem"))
        if not (mounted_private.is_file() and mounted_public.is_file()):
            if len(SERVICE_ROOT.parents) < 2:
                return
            mounted_private = SERVICE_ROOT.parents[1] / "infra" / "keys" / "dev-jwt-private.pem"
            mounted_public = SERVICE_ROOT.parents[1] / "infra" / "keys" / "dev-jwt-public.pem"
        if not (mounted_private.is_file() and mounted_public.is_file()):
            return
        real_app = create_app(private_key_path=str(mounted_private), ttl_seconds=120)
        real_client = TestClient(real_app)
        resp = real_client.post("/api/v1/dev-auth/token", json={"userId": "dev-user-bob", "persona": "USER"})
        self.assertEqual(resp.status_code, 200)
        pub = load_pem_public_key(mounted_public.read_bytes())
        decoded = jwt.decode(resp.json()["accessToken"], key=pub, algorithms=["RS256"], audience="circle-api")
        self.assertEqual(decoded["sub"], "dev-user-bob")
        self.assertEqual(decoded["roles"], ["circle-member"])


if __name__ == "__main__":
    unittest.main()
