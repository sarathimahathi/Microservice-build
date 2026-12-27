import os
import sys
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

SERVICE_ROOT = Path(__file__).resolve().parents[1]
if str(SERVICE_ROOT) not in sys.path:
    sys.path.insert(0, str(SERVICE_ROOT))

os.environ["MOCK_GROUP_DISABLE_AUTO_CREATE"] = "true"

from app import create_app  # noqa: E402
from fixtures import (  # noqa: E402
    PHOTOS_DISABLED_GROUP_ID,
    PRIMARY_GROUP_ID,
    UNKNOWN_GROUP_ID,
    USER_ALICE,
    USER_BOB,
    USER_CAROL,
    USER_NON_MEMBER,
    USER_UNREGISTERED,
)


def generate_ephemeral_rsa_pair():
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    return private_key, private_key.public_key()


def sign_test_token(
    private_key,
    subject: str | None,
    *,
    expired: bool = False,
    audience: str | None = "circle-api",
) -> str:
    now = datetime.now(timezone.utc)
    exp = now - timedelta(minutes=5) if expired else now + timedelta(minutes=15)
    claims: dict[str, object] = {
        "iat": int(now.timestamp()),
        "exp": int(exp.timestamp()),
        "roles": ["circle-member"],
    }
    if subject is not None:
        claims["sub"] = subject
    if audience is not None:
        claims["aud"] = audience
    return jwt.encode(claims, private_key, algorithm="RS256")


class MockGroupServiceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.private_key, cls.public_key = generate_ephemeral_rsa_pair()
        cls.other_private_key, _ = generate_ephemeral_rsa_pair()
        cls.app = create_app(public_key=cls.public_key)
        cls.client = TestClient(cls.app)

    def test_health_endpoint(self) -> None:
        resp = self.client.get("/health")
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.json()["status"], "UP")

    def test_group_directory_listing_returns_plain_json_list_scoped_to_member(self) -> None:
        missing = self.client.get("/api/groups")
        self.assertEqual(missing.status_code, 401)

        alice_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_ALICE)}"},
        )
        self.assertEqual(alice_resp.status_code, 200)
        alice_groups = alice_resp.json()
        self.assertIsInstance(alice_groups, list)
        self.assertEqual(
            [g["id"] for g in alice_groups],
            [PRIMARY_GROUP_ID, PHOTOS_DISABLED_GROUP_ID],
        )
        self.assertEqual(alice_groups[0]["owner"], USER_ALICE)
        self.assertNotIn("role", alice_groups[0]["members"][0])
        self.assertNotIn("description", alice_groups[0])

        bob_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_BOB)}"},
        )
        self.assertEqual(bob_resp.status_code, 200)
        self.assertEqual([g["id"] for g in bob_resp.json()], [PRIMARY_GROUP_ID])

        carol_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_CAROL)}"},
        )
        self.assertEqual(carol_resp.status_code, 200)
        self.assertEqual([g["id"] for g in carol_resp.json()], [PHOTOS_DISABLED_GROUP_ID])

        outsider_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_NON_MEMBER)}"},
        )
        self.assertEqual(outsider_resp.status_code, 200)
        self.assertEqual(outsider_resp.json(), [])

    def test_existing_group_lookup_for_authorized_member(self) -> None:
        token = sign_test_token(self.private_key, USER_ALICE)
        resp = self.client.get(
            f"/api/groups/{PRIMARY_GROUP_ID}",
            headers={"Authorization": f"Bearer {token}"},
        )
        self.assertEqual(resp.status_code, 200)
        body = resp.json()
        self.assertEqual(body["id"], PRIMARY_GROUP_ID)
        self.assertEqual(body["rules"]["expenses"], True)
        self.assertEqual(body["rules"]["photos"], True)
        self.assertEqual(body["rules"]["minimum"], 2)
        self.assertEqual(body["rules"]["imageMb"], 10)
        self.assertEqual(body["rules"]["storageMb"], 500)
        uids = {member["uid"] for member in body["members"]}
        self.assertEqual(uids, {USER_ALICE, USER_BOB})
        for member in body["members"]:
            self.assertIn("name", member)
            self.assertIn("membership", member)

    def test_authorize_endpoint_for_gateway_forward_auth(self) -> None:
        missing = self.client.get("/api/groups/authorize")
        self.assertEqual(missing.status_code, 401)

        token = sign_test_token(self.private_key, USER_ALICE)
        ok_resp = self.client.get(
            "/api/groups/authorize",
            headers={"Authorization": f"Bearer {token}", "X-Request-Id": "req-123"},
        )
        self.assertEqual(ok_resp.status_code, 200)
        self.assertEqual(ok_resp.headers.get("X-Request-Id"), "req-123")
        self.assertEqual(ok_resp.json()["status"], "AUTHORIZED")

        outsider_token = sign_test_token(self.private_key, USER_NON_MEMBER)
        denied_resp = self.client.get(
            "/api/groups/authorize",
            headers={"Authorization": f"Bearer {outsider_token}", "X-Group-Id": PRIMARY_GROUP_ID},
        )
        self.assertEqual(denied_resp.status_code, 403)

    def test_unregistered_profile_returns_428(self) -> None:
        token = sign_test_token(self.private_key, USER_UNREGISTERED)
        self.assertEqual(
            self.client.get("/api/groups", headers={"Authorization": f"Bearer {token}"}).status_code,
            428,
        )
        self.assertEqual(
            self.client.get("/api/groups/authorize", headers={"Authorization": f"Bearer {token}"}).status_code,
            428,
        )
        self.assertEqual(
            self.client.get(f"/api/groups/{PRIMARY_GROUP_ID}", headers={"Authorization": f"Bearer {token}"}).status_code,
            428,
        )

    def test_unknown_group_returns_404_and_invalid_uuid_returns_400(self) -> None:
        token = sign_test_token(self.private_key, USER_ALICE)
        self.assertEqual(
            self.client.get(
                f"/api/groups/{UNKNOWN_GROUP_ID}",
                headers={"Authorization": f"Bearer {token}"},
            ).status_code,
            404,
        )
        self.assertEqual(
            self.client.get(
                "/api/groups/not-a-valid-uuid",
                headers={"Authorization": f"Bearer {token}"},
            ).status_code,
            400,
        )

    def test_missing_expired_wrong_audience_and_wrong_key_tokens_return_401(self) -> None:
        self.assertEqual(self.client.get(f"/api/groups/{PRIMARY_GROUP_ID}").status_code, 401)

        expired = sign_test_token(self.private_key, USER_ALICE, expired=True)
        self.assertEqual(
            self.client.get(
                f"/api/groups/{PRIMARY_GROUP_ID}",
                headers={"Authorization": f"Bearer {expired}"},
            ).status_code,
            401,
        )

        wrong_aud = sign_test_token(self.private_key, USER_ALICE, audience="wrong-api")
        self.assertEqual(
            self.client.get(
                f"/api/groups/{PRIMARY_GROUP_ID}",
                headers={"Authorization": f"Bearer {wrong_aud}"},
            ).status_code,
            401,
        )

        forged = sign_test_token(self.other_private_key, USER_ALICE)
        self.assertEqual(
            self.client.get(
                f"/api/groups/{PRIMARY_GROUP_ID}",
                headers={"Authorization": f"Bearer {forged}"},
            ).status_code,
            401,
        )

        blank_sub = sign_test_token(self.private_key, "   ")
        self.assertEqual(
            self.client.get(
                f"/api/groups/{PRIMARY_GROUP_ID}",
                headers={"Authorization": f"Bearer {blank_sub}"},
            ).status_code,
            401,
        )

    def test_non_member_returns_403_and_photos_disabled_exposes_false_rule(self) -> None:
        non_member_token = sign_test_token(self.private_key, USER_NON_MEMBER)
        self.assertEqual(
            self.client.get(
                f"/api/groups/{PRIMARY_GROUP_ID}",
                headers={"Authorization": f"Bearer {non_member_token}"},
            ).status_code,
            403,
        )

        carol_token = sign_test_token(self.private_key, USER_CAROL)
        resp = self.client.get(
            f"/api/groups/{PHOTOS_DISABLED_GROUP_ID}",
            headers={"Authorization": f"Bearer {carol_token}"},
        )
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.json()["rules"]["photos"], False)

    def test_old_validate_endpoint_is_removed(self) -> None:
        resp = self.client.post(
            f"/internal/groups/{PRIMARY_GROUP_ID}/members/validate",
            json={
                "groupId": PRIMARY_GROUP_ID,
                "actorUserId": USER_ALICE,
                "memberUserIds": [USER_ALICE, USER_BOB],
            },
        )
        self.assertIn(resp.status_code, (404, 405))


if __name__ == "__main__":
    unittest.main()
