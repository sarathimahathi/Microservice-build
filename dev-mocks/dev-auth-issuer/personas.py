"""
Constrained development personas and synthetic users for dev-auth-issuer.
Never accepts arbitrary role lists or arbitrary JWT claims from callers.
"""

from enum import Enum


class DevPersona(str, Enum):
    USER = "USER"
    MODERATOR = "MODERATOR"
    ADMIN = "ADMIN"


PERSONA_ROLES: dict[DevPersona, tuple[str, ...]] = {
    DevPersona.USER: ("USER",),
    DevPersona.MODERATOR: ("MODERATOR",),
    DevPersona.ADMIN: ("ADMIN",),
}

# Synthetic users aligned with Mock Group Service fixtures.
# Note: dev-user-outsider is intentionally restricted to USER only.
ALLOWED_USER_PERSONAS: dict[str, frozenset[DevPersona]] = {
    "dev-user-alice": frozenset({DevPersona.USER, DevPersona.MODERATOR, DevPersona.ADMIN}),
    "dev-user-bob": frozenset({DevPersona.USER, DevPersona.MODERATOR}),
    "dev-user-carol": frozenset({DevPersona.USER, DevPersona.MODERATOR, DevPersona.ADMIN}),
    "dev-user-outsider": frozenset({DevPersona.USER}),
}


def resolve_roles_for_selection(user_id: str, persona: DevPersona) -> tuple[str, ...] | None:
    """
    Validates user_id + persona combination against the constrained allowlist.
    Returns exact role claims tuple if valid, or None if invalid.
    """
    allowed = ALLOWED_USER_PERSONAS.get(user_id)
    if allowed is None or persona not in allowed:
        return None
    return PERSONA_ROLES[persona]
