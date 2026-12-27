"""
Deterministic development-only group and user fixtures for local testing.
Never contains real user information or production identifiers.
"""

from copy import deepcopy
from typing import Any

PRIMARY_GROUP_ID = "11111111-1111-4111-8111-111111111111"
PHOTOS_DISABLED_GROUP_ID = "22222222-2222-4222-8222-222222222222"
UNKNOWN_GROUP_ID = "99999999-9999-4999-8999-999999999999"

USER_ALICE = "dev-user-alice"
USER_BOB = "dev-user-bob"
USER_CAROL = "dev-user-carol"
USER_NON_MEMBER = "dev-user-outsider"

GROUP_ORDER: tuple[str, ...] = (
    PRIMARY_GROUP_ID,
    PHOTOS_DISABLED_GROUP_ID,
)

_FIXTURE_GROUPS: dict[str, dict[str, Any]] = {
    PRIMARY_GROUP_ID: {
        "id": PRIMARY_GROUP_ID,
        "name": "CircleUp Dev Shared Group",
        "description": "Primary demo group with expenses, settlements, media gallery, and albums enabled.",
        "owner": USER_ALICE,
        "invite": "99999999-9999-4999-8999-999999999111",
        "members": [
            {
                "uid": USER_ALICE,
                "name": "Alice (Dev)",
                "role": "OWNER",
                "membership": "aaaaaaaa-aaaa-4aaa-8aaa-000000000001",
            },
            {
                "uid": USER_BOB,
                "name": "Bob (Dev)",
                "role": "MEMBER",
                "membership": "aaaaaaaa-aaaa-4aaa-8aaa-000000000002",
            },
        ],
        "rules": {
            "capacity": 50,
            "expenses": True,
            "events": True,
            "pins": True,
            "minimum": 2,
            "registerMin": 1,
            "registerMax": 50,
            "joinMin": 1,
            "joinMax": 50,
            "photos": True,
            "calls": True,
            "imageMb": 10,
            "storageMb": 500,
            "participants": 50,
            "minutes": 60,
        },
    },
    PHOTOS_DISABLED_GROUP_ID: {
        "id": PHOTOS_DISABLED_GROUP_ID,
        "name": "CircleUp Dev Photos Disabled Group",
        "description": "Policy-restricted demo group where expenses work normally and photo uploads are disabled.",
        "owner": USER_ALICE,
        "invite": "99999999-9999-4999-8999-999999999222",
        "members": [
            {
                "uid": USER_ALICE,
                "name": "Alice (Dev)",
                "role": "OWNER",
                "membership": "bbbbbbbb-bbbb-4bbb-8bbb-000000000001",
            },
            {
                "uid": USER_CAROL,
                "name": "Carol (Dev)",
                "role": "MEMBER",
                "membership": "bbbbbbbb-bbbb-4bbb-8bbb-000000000002",
            },
        ],
        "rules": {
            "capacity": 20,
            "expenses": True,
            "events": True,
            "pins": False,
            "minimum": 1,
            "registerMin": 1,
            "registerMax": 20,
            "joinMin": 1,
            "joinMax": 20,
            "photos": False,
            "calls": False,
            "imageMb": 10,
            "storageMb": 100,
            "participants": 20,
            "minutes": 30,
        },
    },
}


def get_fixture_group(group_id: str) -> dict[str, Any] | None:
    """Returns a deep copy of a sample group fixture by lowercase UUID."""
    group = _FIXTURE_GROUPS.get(group_id.lower())
    return deepcopy(group) if group is not None else None


def get_fixture_member_uids(group: dict[str, Any]) -> set[str]:
    """Extracts trimmed member UIDs from a fixture group dictionary."""
    return {
        str(member["uid"]).strip()
        for member in group.get("members", [])
        if member and str(member.get("uid", "")).strip()
    }


def list_fixture_groups_for_user(user_id: str) -> list[dict[str, Any]]:
    """Returns deep copies of all deterministic groups where the authenticated caller is a member."""
    normalized = user_id.strip()
    if not normalized:
        return []
    visible: list[dict[str, Any]] = []
    for group_id in GROUP_ORDER:
        group = _FIXTURE_GROUPS.get(group_id)
        if group is not None and normalized in get_fixture_member_uids(group):
            visible.append(deepcopy(group))
    return visible
