"""
Constrained development personas and synthetic users for dev-auth-issuer.
Mirrors real Keycloak realm `circle` role names (`circle-member`, `circle-admin`).
Never accepts arbitrary role lists or arbitrary JWT claims from callers.
"""

from enum import Enum


class DevPersona(str, Enum):
    USER = "USER"
    ADMIN = "ADMIN"


PERSONA_ROLES: dict[DevPersona, tuple[str, ...]] = {
    DevPersona.USER: ("circle-member",),
    DevPersona.ADMIN: ("circle-member", "circle-admin"),
}

_PERSONA_ALIASES: dict[str, DevPersona] = {
    "USER": DevPersona.USER,
    "CIRCLE-MEMBER": DevPersona.USER,
    "ADMIN": DevPersona.ADMIN,
    "CIRCLE-ADMIN": DevPersona.ADMIN,
}

# Synthetic users aligned with Mock Group Service fixtures.
# Note: dev-user-outsider is intentionally restricted to USER (circle-member) only.
ALLOWED_USER_PERSONAS: dict[str, frozenset[DevPersona]] = {
    "dev-user-alice": frozenset({DevPersona.USER, DevPersona.ADMIN}),
    "dev-user-bob": frozenset({DevPersona.USER}),
    "dev-user-carol": frozenset({DevPersona.USER, DevPersona.ADMIN}),
    "dev-user-outsider": frozenset({DevPersona.USER}),
    "dev-user-unregistered": frozenset({DevPersona.USER}),
}


def parse_persona(raw_persona: str) -> DevPersona | None:
    """Normalizes persona or Keycloak role name to a supported DevPersona."""
    return _PERSONA_ALIASES.get(raw_persona.strip().upper())


def resolve_roles_for_selection(user_id: str, persona: DevPersona) -> tuple[str, ...] | None:
    """
    Validates user_id + persona combination against the constrained allowlist.
    Returns exact role claims tuple if valid, or None if invalid.
    """
    allowed = ALLOWED_USER_PERSONAS.get(user_id)
    if allowed is None or persona not in allowed:
        return None
    return PERSONA_ROLES[persona]
