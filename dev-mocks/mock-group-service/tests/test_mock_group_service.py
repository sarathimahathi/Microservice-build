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
)


def generate_ephemeral_rsa_pair():
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    return private_key, private_key.public_key()


def sign_test_token(
    private_key,
    subject: str | None,
    *,
    expired: bool = False,
) -> str:
    now = datetime.now(timezone.utc)
    exp = now - timedelta(minutes=5) if expired else now + timedelta(minutes=15)
    claims: dict[str, object] = {
        "iat": int(now.timestamp()),
        "exp": int(exp.timestamp()),
    }
    if subject is not None:
        claims["sub"] = subject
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

    def test_group_directory_listing_scopes_to_authenticated_member(self) -> None:
        missing = self.client.get("/api/groups")
        self.assertEqual(missing.status_code, 401)

        alice_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_ALICE)}"},
        )
        self.assertEqual(alice_resp.status_code, 200)
        alice_groups = alice_resp.json()["groups"]
        self.assertEqual(
            [g["id"] for g in alice_groups],
            [PRIMARY_GROUP_ID, PHOTOS_DISABLED_GROUP_ID],
        )
        self.assertTrue(alice_groups[0].get("description"))
        self.assertEqual(alice_groups[0]["members"][0]["role"], "OWNER")
        self.assertEqual(alice_groups[0]["members"][1]["role"], "MEMBER")

        bob_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_BOB)}"},
        )
        self.assertEqual(bob_resp.status_code, 200)
        self.assertEqual([g["id"] for g in bob_resp.json()["groups"]], [PRIMARY_GROUP_ID])

        carol_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_CAROL)}"},
        )
        self.assertEqual(carol_resp.status_code, 200)
        self.assertEqual(
            [g["id"] for g in carol_resp.json()["groups"]],
            [PHOTOS_DISABLED_GROUP_ID],
        )

        outsider_resp = self.client.get(
            "/api/groups",
            headers={"Authorization": f"Bearer {sign_test_token(self.private_key, USER_NON_MEMBER)}"},
        )
        self.assertEqual(outsider_resp.status_code, 200)
        self.assertEqual(outsider_resp.json()["groups"], [])

    def test_existing_group_lookup_for_authorized_member(self) -> None:
        token = sign_test_token(self.private_key, USER_ALICE)
        resp = self.client.get(
            f"/api/groups/{PRIMARY_GROUP_ID}",
            headers={"Authorization": f"Bearer {token}"},
        )
        self.assertEqual(resp.status_code, 200)
        body = resp.json()
        self.assertEqual(body["id"], PRIMARY_GROUP_ID)
        self.assertEqual(body["rules"]["photos"], True)
        self.assertEqual(body["rules"]["minimum"], 2)
        uids = {member["uid"] for member in body["members"]}
        self.assertEqual(uids, {USER_ALICE, USER_BOB})
        for member in body["members"]:
            self.assertIn("name", member)
            self.assertIn("membership", member)

    def test_unknown_group_returns_404(self) -> None:
        token = sign_test_token(self.private_key, USER_ALICE)
        resp = self.client.get(
            f"/api/groups/{UNKNOWN_GROUP_ID}",
            headers={"Authorization": f"Bearer {token}"},
        )
        self.assertEqual(resp.status_code, 404)

    def test_invalid_uuid_returns_400(self) -> None:
        token = sign_test_token(self.private_key, USER_ALICE)
        resp = self.client.get(
            "/api/groups/not-a-valid-uuid",
            headers={"Authorization": f"Bearer {token}"},
        )
        self.assertEqual(resp.status_code, 400)

    def test_missing_expired_and_wrong_key_tokens_return_401(self) -> None:
        missing = self.client.get(f"/api/groups/{PRIMARY_GROUP_ID}")
        self.assertEqual(missing.status_code, 401)

        expired = sign_test_token(self.private_key, USER_ALICE, expired=True)
        expired_resp = self.client.get(
            f"/api/groups/{PRIMARY_GROUP_ID}",
            headers={"Authorization": f"Bearer {expired}"},
        )
        self.assertEqual(expired_resp.status_code, 401)

        forged = sign_test_token(self.other_private_key, USER_ALICE)
        forged_resp = self.client.get(
            f"/api/groups/{PRIMARY_GROUP_ID}",
            headers={"Authorization": f"Bearer {forged}"},
        )
        self.assertEqual(forged_resp.status_code, 401)

        blank_sub = sign_test_token(self.private_key, "   ")
        blank_resp = self.client.get(
            f"/api/groups/{PRIMARY_GROUP_ID}",
            headers={"Authorization": f"Bearer {blank_sub}"},
        )
        self.assertEqual(blank_resp.status_code, 401)

    def test_non_member_returns_403(self) -> None:
        token = sign_test_token(self.private_key, USER_NON_MEMBER)
        resp = self.client.get(
            f"/api/groups/{PRIMARY_GROUP_ID}",
            headers={"Authorization": f"Bearer {token}"},
        )
        self.assertEqual(resp.status_code, 403)

    def test_photos_disabled_group_exposes_photos_false_rule(self) -> None:
        token = sign_test_token(self.private_key, USER_CAROL)
        resp = self.client.get(
            f"/api/groups/{PHOTOS_DISABLED_GROUP_ID}",
            headers={"Authorization": f"Bearer {token}"},
        )
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.json()["rules"]["photos"], False)

    def test_expense_actor_and_member_validation_valid_group(self) -> None:
        resp = self.client.post(
            f"/internal/groups/{PRIMARY_GROUP_ID}/members/validate",
            json={
                "groupId": PRIMARY_GROUP_ID,
                "actorUserId": USER_ALICE,
                "memberUserIds": [USER_ALICE, USER_BOB],
            },
        )
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(
            resp.json(),
            {"groupExists": True, "actorAuthorized": True, "allMembersValid": True},
        )

    def test_expense_non_member_actor_and_mixed_members_return_truthful_booleans(self) -> None:
        non_member_actor = self.client.post(
            f"/internal/groups/{PRIMARY_GROUP_ID}/members/validate",
            json={
                "groupId": PRIMARY_GROUP_ID,
                "actorUserId": USER_NON_MEMBER,
                "memberUserIds": [USER_ALICE, USER_BOB],
            },
        )
        self.assertEqual(non_member_actor.status_code, 200)
        self.assertEqual(
            non_member_actor.json(),
            {"groupExists": True, "actorAuthorized": False, "allMembersValid": True},
        )

        mixed_members = self.client.post(
            f"/internal/groups/{PRIMARY_GROUP_ID}/members/validate",
            json={
                "groupId": PRIMARY_GROUP_ID,
                "actorUserId": USER_ALICE,
                "memberUserIds": [USER_ALICE, USER_NON_MEMBER],
            },
        )
        self.assertEqual(mixed_members.status_code, 200)
        self.assertEqual(
            mixed_members.json(),
            {"groupExists": True, "actorAuthorized": True, "allMembersValid": False},
        )

    def test_expense_unknown_group_returns_false_flags(self) -> None:
        resp = self.client.post(
            f"/internal/groups/{UNKNOWN_GROUP_ID}/members/validate",
            json={
                "groupId": UNKNOWN_GROUP_ID,
                "actorUserId": USER_ALICE,
                "memberUserIds": [USER_ALICE],
            },
        )
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(
            resp.json(),
            {"groupExists": False, "actorAuthorized": False, "allMembersValid": False},
        )


if __name__ == "__main__":
    unittest.main()
