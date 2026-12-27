"""
DEVELOPMENT-ONLY RS256 JWT Token Issuer for local CircleUp testing.

NOT FOR PRODUCTION USE.
Loads infra/keys/dev-jwt-private.pem read-only and mints short-lived tokens
only for constrained synthetic test users and personas.
"""

from __future__ import annotations

import logging
import os
import threading
import time
import uuid
from collections import deque
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

import jwt
from cryptography.hazmat.primitives.asymmetric.rsa import RSAPrivateKey
from cryptography.hazmat.primitives.serialization import load_pem_private_key
from fastapi import FastAPI, HTTPException, Request, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field

from personas import ALLOWED_USER_PERSONAS, DevPersona, parse_persona, resolve_roles_for_selection

logger = logging.getLogger("dev-auth-issuer")
logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s : %(message)s")

DEFAULT_AUDIENCE = "circle-api"
DEFAULT_TTL_SECONDS = 300
MIN_TTL_SECONDS = 60
MAX_TTL_SECONDS = 900
DEFAULT_RATE_LIMIT_MAX_REQUESTS = 30
RATE_LIMIT_WINDOW_SECONDS = 60


class IssueDevTokenRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    userId: str = Field(..., min_length=1, max_length=64)
    persona: str = Field(..., min_length=1, max_length=32)


class IssuedUserMetadata(BaseModel):
    sub: str
    roles: list[str]


class IssueDevTokenResponse(BaseModel):
    accessToken: str
    tokenType: str = "Bearer"
    expiresIn: int
    user: IssuedUserMetadata


class SlidingWindowRateLimiter:
    """In-memory per-client sliding-window limiter for local token issuance safety."""

    def __init__(self, max_requests: int, window_seconds: int) -> None:
        self._max_requests = max(1, max_requests)
        self._window_seconds = max(1, window_seconds)
        self._buckets: dict[str, deque[float]] = {}
        self._lock = threading.Lock()

    def allow(self, client_key: str, now_monotonic: float | None = None) -> bool:
        now = time.monotonic() if now_monotonic is None else now_monotonic
        cutoff = now - self._window_seconds
        with self._lock:
            bucket = self._buckets.setdefault(client_key, deque())
            while bucket and bucket[0] <= cutoff:
                bucket.popleft()
            if len(bucket) >= self._max_requests:
                return False
            bucket.append(now)
            return True


def load_rsa_private_key(private_key_path: str) -> RSAPrivateKey:
    path = Path(private_key_path)
    if not path.is_file():
        raise RuntimeError(f"Development JWT private key file not found: {private_key_path}")
    loaded = load_pem_private_key(path.read_bytes(), password=None)
    if not isinstance(loaded, RSAPrivateKey):
        raise RuntimeError("Configured private key is not an RSA private key")
    return loaded


def parse_ttl_seconds(raw_ttl: str | None) -> int:
    if raw_ttl is None or not raw_ttl.strip():
        return DEFAULT_TTL_SECONDS
    parsed = int(raw_ttl.strip())
    if parsed < MIN_TTL_SECONDS or parsed > MAX_TTL_SECONDS:
        raise ValueError(
            f"DEV_AUTH_TOKEN_TTL_SECONDS must be between {MIN_TTL_SECONDS} and {MAX_TTL_SECONDS}"
        )
    return parsed


def create_app(
    *,
    private_key_path: str | None = None,
    private_key: RSAPrivateKey | None = None,
    ttl_seconds: int | None = None,
    issuer: str | None = None,
    audience: str | None = None,
    rate_limit_max_requests: int | None = None,
) -> FastAPI:
    resolved_key = private_key or load_rsa_private_key(
        private_key_path
        or os.environ.get("DEV_AUTH_PRIVATE_KEY_LOCATION", "/app/keys/jwt-private.pem")
    )
    resolved_ttl = (
        ttl_seconds
        if ttl_seconds is not None
        else parse_ttl_seconds(os.environ.get("DEV_AUTH_TOKEN_TTL_SECONDS"))
    )
    if resolved_ttl < MIN_TTL_SECONDS or resolved_ttl > MAX_TTL_SECONDS:
        raise ValueError(
            f"Token TTL must be between {MIN_TTL_SECONDS} and {MAX_TTL_SECONDS} seconds"
        )

    resolved_issuer = (
        (issuer.strip() or None)
        if issuer is not None
        else (os.environ.get("DEV_AUTH_ISSUER", "").strip() or None)
    )
    if audience is not None:
        resolved_audience = audience.strip() or None
    else:
        env_audience = os.environ.get("DEV_AUTH_AUDIENCE")
        resolved_audience = (env_audience.strip() or None) if env_audience is not None else DEFAULT_AUDIENCE
    max_requests = (
        rate_limit_max_requests
        if rate_limit_max_requests is not None
        else int(os.environ.get("DEV_AUTH_RATE_LIMIT_MAX", str(DEFAULT_RATE_LIMIT_MAX_REQUESTS)))
    )
    limiter = SlidingWindowRateLimiter(max_requests, RATE_LIMIT_WINDOW_SECONDS)

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        logger.warning(
            "Starting DEVELOPMENT-ONLY RS256 JWT Token Issuer (ttl=%ss). Never use in production.",
            resolved_ttl,
        )
        yield

    application = FastAPI(
        title="CircleUp Development-Only JWT Token Issuer",
        description="Temporary local testing token issuer. Do not deploy to production.",
        version="0.1.0-dev-only",
        lifespan=lifespan,
    )

    @application.get("/health")
    def health() -> dict[str, str]:
        return {"status": "UP", "mode": "development-only-token-issuer"}

    @application.post(
        "/api/v1/dev-auth/token",
        response_model=IssueDevTokenResponse,
        responses={400: {"description": "Invalid user or persona"}, 429: {"description": "Rate limit exceeded"}},
    )
    def issue_token(payload: IssueDevTokenRequest, request: Request) -> IssueDevTokenResponse | JSONResponse:
        client_host = request.client.host if request.client and request.client.host else "local"
        if not limiter.allow(client_host):
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="Too many dev-auth token requests. Please retry shortly.",
            )

        normalized_user = payload.userId.strip()
        if normalized_user not in ALLOWED_USER_PERSONAS:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Unsupported development user identifier.",
            )

        selected_persona = parse_persona(payload.persona)
        if selected_persona is None:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Unsupported persona. Allowed: USER, ADMIN (or circle-member, circle-admin).",
            )

        roles = resolve_roles_for_selection(normalized_user, selected_persona)
        if roles is None:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"User '{normalized_user}' is not eligible for persona '{selected_persona.value}'.",
            )

        now = int(time.time())
        claims: dict[str, Any] = {
            "sub": normalized_user,
            "roles": list(roles),
            "iat": now,
            "nbf": now,
            "exp": now + resolved_ttl,
            "jti": str(uuid.uuid4()),
        }
        if resolved_issuer:
            claims["iss"] = resolved_issuer
        if resolved_audience:
            claims["aud"] = resolved_audience

        signed_token = jwt.encode(claims, resolved_key, algorithm="RS256")
        logger.info("Issued dev RS256 token for sub=%s roles=%s", normalized_user, list(roles))

        return JSONResponse(
            status_code=status.HTTP_200_OK,
            headers={"Cache-Control": "no-store", "Pragma": "no-cache"},
            content=IssueDevTokenResponse(
                accessToken=signed_token,
                tokenType="Bearer",
                expiresIn=resolved_ttl,
                user=IssuedUserMetadata(sub=normalized_user, roles=list(roles)),
            ).model_dump(),
        )

    return application


if os.environ.get("DEV_AUTH_DISABLE_AUTO_CREATE", "").lower() != "true":
    app = create_app()
