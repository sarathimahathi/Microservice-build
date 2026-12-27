"""
DEVELOPMENT-ONLY Mock Group Service for local CircleUp E2E integration testing.

NOT FOR PRODUCTION USE. Mirrors the real Group Service endpoints:
  - GET /api/groups -> plain JSON list of caller's groups (428 if profile unregistered)
  - GET /api/groups/authorize -> gateway forward-auth check (401/428/403/200)
  - GET /api/groups/{group_id} -> group details + members + rules (401/428/404/403/200)
"""

from __future__ import annotations

import logging
import os
import re
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any
from uuid import UUID

import jwt
from cryptography.hazmat.primitives.asymmetric.rsa import RSAPublicKey
from cryptography.hazmat.primitives.serialization import load_pem_public_key
from fastapi import FastAPI, Header, HTTPException, Query, Response, status

from fixtures import (
    USER_UNREGISTERED,
    get_fixture_group,
    get_fixture_member_uids,
    list_fixture_groups_for_user,
)

logger = logging.getLogger("mock-group-service")
logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s : %(message)s")

DEFAULT_AUDIENCE = "circle-api"
CANONICAL_UUID_RE = re.compile(
    r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
    re.IGNORECASE,
)


def load_rsa_public_key(public_key_path: str) -> RSAPublicKey:
    path = Path(public_key_path)
    if not path.is_file():
        raise RuntimeError(f"Mock Group Service public key file not found: {public_key_path}")
    loaded = load_pem_public_key(path.read_bytes())
    if not isinstance(loaded, RSAPublicKey):
        raise RuntimeError("Configured public key is not an RSA public key")
    return loaded


def parse_canonical_uuid(raw_id: str) -> str:
    trimmed = raw_id.strip()
    if not CANONICAL_UUID_RE.match(trimmed):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="groupId must be a canonical UUID",
        )
    try:
        parsed = UUID(trimmed)
    except ValueError as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="groupId must be a valid UUID",
        ) from exc
    return str(parsed)


def extract_verified_subject(
    authorization_header: str | None,
    public_key: RSAPublicKey,
    expected_issuer: str | None = None,
    expected_audience: str | None = None,
) -> str:
    if not authorization_header or not authorization_header.startswith("Bearer "):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing or invalid Bearer token",
        )

    token = authorization_header[len("Bearer ") :].strip()
    if not token:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Bearer token is empty",
        )

    decode_options: dict[str, Any] = {
        "require": ["sub", "exp"],
        "verify_signature": True,
        "verify_exp": True,
        "verify_nbf": True,
        "verify_aud": bool(expected_audience),
        "verify_iss": bool(expected_issuer),
    }

    try:
        claims = jwt.decode(
            token,
            key=public_key,
            algorithms=["RS256"],
            issuer=expected_issuer or None,
            audience=expected_audience or None,
            options=decode_options,
        )
    except jwt.InvalidTokenError as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Bearer token failed verification",
        ) from exc

    subject = claims.get("sub")
    if not isinstance(subject, str) or not subject.strip():
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Token subject claim is missing or blank",
        )
    return subject.strip()


def require_registered_profile(caller_sub: str) -> None:
    if caller_sub == USER_UNREGISTERED:
        raise HTTPException(
            status_code=status.HTTP_428_PRECONDITION_REQUIRED,
            detail="Profile is not registered",
        )


def create_app(
    *,
    public_key_path: str | None = None,
    public_key: RSAPublicKey | None = None,
    expected_issuer: str | None = None,
    expected_audience: str | None = None,
) -> FastAPI:
    resolved_key = public_key or load_rsa_public_key(
        public_key_path
        or os.environ.get("MOCK_GROUP_JWT_PUBLIC_KEY_LOCATION", "/app/keys/jwt-public.pem")
    )
    resolved_issuer = (
        (expected_issuer.strip() or None)
        if expected_issuer is not None
        else (os.environ.get("MOCK_GROUP_JWT_ISSUER", "").strip() or None)
    )
    if expected_audience is not None:
        resolved_audience = expected_audience.strip() or None
    else:
        env_audience = os.environ.get("MOCK_GROUP_JWT_AUDIENCE")
        resolved_audience = (env_audience.strip() or None) if env_audience is not None else DEFAULT_AUDIENCE

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        logger.warning(
            "Starting DEVELOPMENT-ONLY Mock Group Service (RS256 verification active; never use in production)."
        )
        yield

    application = FastAPI(
        title="CircleUp Development Mock Group Service",
        description="Temporary local testing substitute matching real Group Service contracts.",
        version="0.2.0-dev-mock",
        lifespan=lifespan,
    )

    @application.get("/health")
    def health() -> dict[str, str]:
        return {"status": "UP", "mode": "development-only-mock"}

    @application.get("/api/groups")
    def list_groups(
        authorization: str | None = Header(default=None),
    ) -> list[dict[str, Any]]:
        caller_sub = extract_verified_subject(
            authorization,
            resolved_key,
            expected_issuer=resolved_issuer,
            expected_audience=resolved_audience,
        )
        require_registered_profile(caller_sub)
        return list_fixture_groups_for_user(caller_sub)

    @application.get("/api/groups/authorize")
    def authorize_request(
        response: Response,
        authorization: str | None = Header(default=None),
        x_request_id: str | None = Header(default=None, alias="X-Request-Id"),
        x_group_id: str | None = Header(default=None, alias="X-Group-Id"),
        group_id: str | None = Query(default=None, alias="groupId"),
    ) -> dict[str, str]:
        caller_sub = extract_verified_subject(
            authorization,
            resolved_key,
            expected_issuer=resolved_issuer,
            expected_audience=resolved_audience,
        )
        require_registered_profile(caller_sub)

        target_group = group_id or x_group_id
        if target_group:
            canonical_group_id = parse_canonical_uuid(target_group)
            group = get_fixture_group(canonical_group_id)
            if group is None:
                raise HTTPException(
                    status_code=status.HTTP_404_NOT_FOUND,
                    detail="Group not found",
                )
            if caller_sub not in get_fixture_member_uids(group):
                raise HTTPException(
                    status_code=status.HTTP_403_FORBIDDEN,
                    detail="Actor is not a member of this group",
                )

        if x_request_id and x_request_id.strip():
            response.headers["X-Request-Id"] = x_request_id.strip()
        return {"status": "AUTHORIZED", "sub": caller_sub}

    @application.get("/api/groups/{group_id}")
    def get_group(
        group_id: str,
        authorization: str | None = Header(default=None),
    ) -> dict[str, Any]:
        caller_sub = extract_verified_subject(
            authorization,
            resolved_key,
            expected_issuer=resolved_issuer,
            expected_audience=resolved_audience,
        )
        require_registered_profile(caller_sub)
        canonical_group_id = parse_canonical_uuid(group_id)

        group = get_fixture_group(canonical_group_id)
        if group is None:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Group not found",
            )

        member_uids = get_fixture_member_uids(group)
        if caller_sub not in member_uids:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Actor is not a member of this group",
            )

        return group

    return application


if os.environ.get("MOCK_GROUP_DISABLE_AUTO_CREATE", "").lower() != "true":
    app = create_app()
