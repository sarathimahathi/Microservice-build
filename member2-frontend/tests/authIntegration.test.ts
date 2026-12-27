import assert from 'node:assert/strict';
import test from 'node:test';
import { getVisibleNavRoutes } from '../src/app/router/routes';
import {
  buildAuthSessionFromTokenResponse,
  decodeJwtPayloadForDisplay,
  getAllowedPersonasForUser,
  isSessionActive,
  normalizeRoleClaims,
  resolveSafePostLoginPath,
  sessionHasAnyRole,
  sessionHasRole,
  validateDevLoginSelection,
  type AuthSession,
} from '../src/features/auth/authSession';
import {
  completeKeycloakCallback,
  encodeBase64Url,
  startKeycloakLogin,
  type StorageLike,
} from '../src/features/auth/keycloakPkce';
import { resolveProtectedRouteRedirect } from '../src/features/auth/ProtectedRoute';
import { readAuthConfiguration } from '../src/services/api/config';
import { uploadFileToPresignedTarget } from '../src/features/media/presignedUpload';
import { createAuthApi } from '../src/services/api/authApi';
import { configureApiAuthHandlers, createApiClient } from '../src/services/api/client';
import { createExpenseApi } from '../src/services/api/expenseApi';
import { ApiClientError } from '../src/types/api';
import type { UploadIntentResponse } from '../src/types/media';

function encodeJwtSegment(payload: Record<string, unknown>): string {
  const bytes = new TextEncoder().encode(JSON.stringify(payload));
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function createFakeDevJwt(claims: Record<string, unknown>): string {
  const header = encodeJwtSegment({ alg: 'RS256', typ: 'JWT' });
  const body = encodeJwtSegment(claims);
  return `${header}.${body}.synthetic-signature`;
}

test('successful dev login issues in-memory session and decodes display claims', async () => {
  const nowSec = Math.floor(Date.now() / 1000);
  const jwt = createFakeDevJwt({
    sub: 'dev-user-alice',
    roles: ['USER'],
    iat: nowSec,
    exp: nowSec + 300,
  });

  const capturedCalls: Array<{ path: string; body: unknown; accessToken?: string }> = [];
  const authApi = createAuthApi(async <T>(path: string, options?: { body?: unknown; accessToken?: string }) => {
    capturedCalls.push({ path, body: options?.body, accessToken: options?.accessToken });
    return {
      accessToken: jwt,
      tokenType: 'Bearer',
      expiresIn: 300,
      user: { sub: 'dev-user-alice', roles: ['USER'] },
    } as T;
  });

  const validated = validateDevLoginSelection('dev-user-alice', 'USER');
  assert.deepEqual(validated.value, { userId: 'dev-user-alice', persona: 'USER' });

  const tokenResp = await authApi.issueDevToken(validated.value!);
  assert.equal(capturedCalls[0]?.path, '/api/v1/dev-auth/token');
  assert.equal(capturedCalls[0]?.accessToken, '');

  const session = buildAuthSessionFromTokenResponse(tokenResp, nowSec * 1000);
  assert.equal(session.userId, 'dev-user-alice');
  assert.deepEqual(session.roles, ['USER']);
  assert.equal(session.expiresAtMs, (nowSec + 300) * 1000);
  assert.equal(isSessionActive(session, nowSec * 1000 + 10_000), true);
});

test('invalid login combinations, blank tokens, and expired tokens are rejected safely', () => {
  assert.deepEqual(getAllowedPersonasForUser('dev-user-outsider'), ['USER']);
  const outsiderAdmin = validateDevLoginSelection('dev-user-outsider', 'ADMIN');
  assert.equal(outsiderAdmin.value, undefined);
  assert.equal(outsiderAdmin.error, 'dev-user-outsider is not permitted for persona ADMIN.');

  const unknownPersona = validateDevLoginSelection('dev-user-alice', 'SUPERADMIN');
  assert.equal(unknownPersona.value, undefined);

  assert.throws(
    () =>
      buildAuthSessionFromTokenResponse({
        accessToken: '   ',
        tokenType: 'Bearer',
        expiresIn: 300,
        user: { sub: 'dev-user-alice', roles: ['USER'] },
      }),
    (err: unknown) => err instanceof Error && err.message.includes('empty accessToken'),
  );

  const nowMs = Date.UTC(2026, 11, 25, 13, 0, 0);
  const expiredJwt = createFakeDevJwt({
    sub: 'dev-user-alice',
    roles: ['ADMIN'],
    exp: Math.floor(nowMs / 1000) - 10,
  });
  assert.throws(
    () =>
      buildAuthSessionFromTokenResponse(
        {
          accessToken: expiredJwt,
          tokenType: 'Bearer',
          expiresIn: 300,
          user: { sub: 'dev-user-alice', roles: ['ADMIN'] },
        },
        nowMs,
      ),
    (err: unknown) => err instanceof Error && err.message.includes('already expired'),
  );
  assert.equal(decodeJwtPayloadForDisplay('not-a-jwt'), null);
});

test('token expiry, role checks, and sign-out lifecycle behave deterministically', () => {
  const nowMs = Date.UTC(2026, 11, 25, 13, 0, 0);
  const session: AuthSession = {
    accessToken: createFakeDevJwt({ sub: 'dev-user-carol', roles: ['MODERATOR'], exp: nowMs / 1000 + 60 }),
    userId: 'dev-user-carol',
    roles: ['MODERATOR'],
    expiresAtMs: nowMs + 60_000,
    expiresAtIso: new Date(nowMs + 60_000).toISOString(),
  };

  assert.equal(isSessionActive(session, nowMs + 30_000), true);
  assert.equal(isSessionActive(session, nowMs + 60_000), false);
  assert.equal(isSessionActive(null, nowMs), false);

  assert.equal(sessionHasRole(
    { ...session, expiresAtMs: Date.now() + 60_000 },
    'MODERATOR',
  ), true);
  assert.equal(sessionHasRole(
    { ...session, expiresAtMs: Date.now() + 60_000 },
    'ADMIN',
  ), false);
  assert.equal(sessionHasAnyRole(
    { ...session, expiresAtMs: Date.now() + 60_000 },
    ['ADMIN', 'MODERATOR'],
  ), true);
});

test('automatic Bearer token injection attaches active token cleanly and keeps MinIO upload token-free', async () => {
  let activeToken: string | null = 'active.dev.jwt';
  let unauthorizedEvents = 0;

  const gatewayHeaders: Headers[] = [];
  const request = createApiClient({
    baseUrl: 'http://localhost:9088',
    getAccessToken: () => activeToken,
    onUnauthorized: () => {
      unauthorizedEvents += 1;
      activeToken = null;
    },
    fetchImpl: async (_input, init) => {
      gatewayHeaders.push(new Headers(init?.headers));
      return new Response('[]', { status: 200 });
    },
  });

  const expense = createExpenseApi(request);
  await expense.getGroupBalances('11111111-1111-4111-8111-111111111111');
  assert.equal(gatewayHeaders[0]?.get('Authorization'), 'Bearer active.dev.jwt');
  assert.equal(unauthorizedEvents, 0);

  // Even if global auth handlers are registered, direct MinIO presigned upload sends zero Authorization header.
  configureApiAuthHandlers({ getAccessToken: () => activeToken });
  try {
    const intent: UploadIntentResponse = {
      uploadSessionId: '22222222-2222-4222-8222-000000000001',
      mediaAssetId: '11111111-1111-4111-8111-000000000001',
      groupId: '11111111-1111-4111-8111-111111111111',
      status: 'INITIATED',
      mediaStatus: 'PENDING_UPLOAD',
      expectedContentType: 'image/png',
      expectedSizeBytes: 4,
      uploadUrl: 'http://localhost:9000/circleup-media',
      uploadMethod: 'POST',
      formFields: { key: 'k.png', 'Content-Type': 'image/png' },
      expiresAt: new Date(Date.now() + 120_000).toISOString(),
      createdAt: new Date().toISOString(),
    };
    const file = new File([new Uint8Array([1, 2, 3, 4])], 'k.png', { type: 'image/png' });

    let minioInit: RequestInit | undefined;
    await uploadFileToPresignedTarget({
      intent,
      file,
      fetchImpl: async (_input, init) => {
        minioInit = init;
        return new Response(null, { status: 204 });
      },
    });
    assert.equal(minioInit?.headers, undefined);
  } finally {
    configureApiAuthHandlers(null);
  }
});

test('401 clears active session via onUnauthorized while 403 preserves session', async () => {
  let activeToken: string | null = 'valid.session.jwt';
  let clearedCount = 0;

  const client = createApiClient({
    baseUrl: 'http://localhost:9088',
    getAccessToken: () => activeToken,
    onUnauthorized: () => {
      clearedCount += 1;
      activeToken = null;
    },
    fetchImpl: async (input) => {
      const url = String(input);
      if (url.includes('/admin/audit-logs')) {
        return new Response(JSON.stringify({ status: 403, message: 'ADMIN role required' }), {
          status: 403,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response(JSON.stringify({ status: 401, message: 'Expired JWT' }), {
        status: 401,
        headers: { 'Content-Type': 'application/json' },
      });
    },
  });

  // 403 Forbidden must NOT log out the user or clear session.
  await assert.rejects(
    () => client('/api/v1/admin/audit-logs'),
    (err: unknown) => err instanceof ApiClientError && err.status === 403,
  );
  assert.equal(activeToken, 'valid.session.jwt');
  assert.equal(clearedCount, 0);

  // 401 Unauthorized MUST clear the session cleanly.
  await assert.rejects(
    () => client('/api/v1/groups/11111111-1111-4111-8111-111111111111/balances'),
    (err: unknown) => err instanceof ApiClientError && err.status === 401,
  );
  assert.equal(activeToken, null);
  assert.equal(clearedCount, 1);
});

test('protected route redirection, post-login destination safety, and role-aware navigation enforce session boundaries', () => {
  const nowMs = Date.UTC(2026, 11, 25, 13, 0, 0);
  const unauthDecision = resolveProtectedRouteRedirect(null, '/media', '?groupId=1111', nowMs);
  assert.deepEqual(unauthDecision, {
    allow: false,
    redirectTo: '/login',
    from: '/media?groupId=1111',
  });

  const userSession: AuthSession = {
    accessToken: 'tok-user',
    userId: 'dev-user-alice',
    roles: ['USER'],
    expiresAtMs: Date.now() + 120_000,
    expiresAtIso: new Date(Date.now() + 120_000).toISOString(),
  };
  const expiredUserSession: AuthSession = {
    ...userSession,
    expiresAtMs: nowMs - 1000,
  };

  assert.deepEqual(resolveProtectedRouteRedirect(expiredUserSession, '/expenses', '', nowMs), {
    allow: false,
    redirectTo: '/login',
    from: '/expenses',
  });
  assert.deepEqual(resolveProtectedRouteRedirect(userSession, '/expenses', '', Date.now()), {
    allow: true,
  });

  assert.equal(resolveSafePostLoginPath('/media?groupId=abc', ['USER']), '/media?groupId=abc');
  assert.equal(resolveSafePostLoginPath('/admin/reports/123', ['USER']), '/dashboard');
  assert.equal(resolveSafePostLoginPath('//evil.example', ['USER']), '/dashboard');
  assert.equal(resolveSafePostLoginPath('/login', ['MODERATOR']), '/admin');
  assert.equal(resolveSafePostLoginPath(undefined, ['ADMIN']), '/admin');
  assert.equal(resolveSafePostLoginPath(undefined, ['USER']), '/dashboard');

  const userRoutes = getVisibleNavRoutes(userSession).map((r) => r.path);
  assert.equal(userRoutes.includes('/expenses'), true);
  assert.equal(userRoutes.includes('/media'), true);
  assert.equal(userRoutes.includes('/admin'), false);

  const modRoutes = getVisibleNavRoutes({ ...userSession, roles: ['MODERATOR'] }).map((r) => r.path);
  assert.equal(modRoutes.includes('/admin'), true);

  const adminRoutes = getVisibleNavRoutes({ ...userSession, roles: ['ADMIN'] }).map((r) => r.path);
  assert.equal(adminRoutes.includes('/admin'), true);

  assert.deepEqual(normalizeRoleClaims(['circle-member', 'circle-admin']), [
    'CIRCLE-MEMBER',
    'USER',
    'CIRCLE-ADMIN',
    'ADMIN',
  ]);
  const circleAdminRoutes = getVisibleNavRoutes({
    ...userSession,
    roles: normalizeRoleClaims(['circle-member', 'circle-admin']),
  }).map((r) => r.path);
  assert.equal(circleAdminRoutes.includes('/admin'), true);
});

test('Keycloak PKCE S256 flow exchanges code, verifies state, maps circle-admin, and cleans up transaction', async () => {
  const store = new Map<string, string>();
  const memoryStorage: StorageLike = {
    getItem: (k) => store.get(k) ?? null,
    setItem: (k, v) => {
      store.set(k, v);
    },
    removeItem: (k) => {
      store.delete(k);
    },
  };

  const kcConfig = readAuthConfiguration(
    {
      VITE_AUTH_MODE: 'keycloak',
      VITE_KEYCLOAK_URL: 'http://localhost:8180',
      VITE_KEYCLOAK_REALM: 'circle',
      VITE_KEYCLOAK_CLIENT_ID: 'circle-web',
    },
    'http://localhost:5173',
  );

  let redirectedUrl = '';
  await startKeycloakLogin(kcConfig, {
    returnTo: '/expenses?groupId=11111111-1111-4111-8111-111111111111',
    storage: memoryStorage,
    navigateFn: (url) => {
      redirectedUrl = url;
    },
    nowMs: 1_700_000_000_000,
  });

  const authUrl = new URL(redirectedUrl);
  assert.equal(authUrl.origin + authUrl.pathname, 'http://localhost:8180/realms/circle/protocol/openid-connect/auth');
  assert.equal(authUrl.searchParams.get('client_id'), 'circle-web');
  assert.equal(authUrl.searchParams.get('code_challenge_method'), 'S256');
  assert.equal(authUrl.searchParams.get('response_type'), 'code');
  assert.equal(Boolean(authUrl.searchParams.get('state')), true);
  const challenge = authUrl.searchParams.get('code_challenge')!;
  const storedTxn = JSON.parse(store.get('circleup_pkce_txn')!) as { codeVerifier: string };
  const expectedDigest = await globalThis.crypto.subtle.digest(
    'SHA-256',
    new TextEncoder().encode(storedTxn.codeVerifier),
  );
  assert.equal(challenge, encodeBase64Url(new Uint8Array(expectedDigest)));

  // Rejects state mismatch without calling token endpoint
  await assert.rejects(
    () =>
      completeKeycloakCallback(`?code=abc&state=wrong-state`, kcConfig, {
        storage: memoryStorage,
        nowMs: 1_700_000_005_000,
      }),
    (err: unknown) => err instanceof Error && err.message.includes('state mismatch'),
  );
  assert.equal(store.has('circleup_pkce_txn'), false);

  // Re-run start and complete valid callback
  await startKeycloakLogin(kcConfig, {
    returnTo: '/admin',
    storage: memoryStorage,
    navigateFn: (url) => {
      redirectedUrl = url;
    },
    nowMs: 1_700_000_000_000,
  });
  const validState = new URL(redirectedUrl).searchParams.get('state')!;
  const validVerifier = (JSON.parse(store.get('circleup_pkce_txn')!) as { codeVerifier: string }).codeVerifier;

  const nowSec = Math.floor(1_700_000_005_000 / 1000);
  const kcAccessJwt = createFakeDevJwt({
    sub: 'kc-admin-uuid',
    roles: ['circle-member', 'circle-admin'],
    aud: 'circle-api',
    iss: 'http://localhost:8180/realms/circle',
    exp: nowSec + 300,
  });

  let capturedForm = '';
  const completed = await completeKeycloakCallback(`?code=auth-code-99&state=${validState}`, kcConfig, {
    storage: memoryStorage,
    nowMs: 1_700_000_005_000,
    fetchImpl: async (_input, init) => {
      capturedForm = String(init?.body ?? '');
      return new Response(
        JSON.stringify({
          access_token: kcAccessJwt,
          token_type: 'Bearer',
          expires_in: 300,
          id_token: 'id.token.val',
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      );
    },
  });

  const formParams = new URLSearchParams(capturedForm);
  assert.equal(formParams.get('grant_type'), 'authorization_code');
  assert.equal(formParams.get('client_id'), 'circle-web');
  assert.equal(formParams.get('code'), 'auth-code-99');
  assert.equal(formParams.get('code_verifier'), validVerifier);
  assert.equal(completed.session.userId, 'kc-admin-uuid');
  assert.equal(completed.session.roles.includes('ADMIN'), true);
  assert.equal(completed.returnTo, '/admin');
  assert.equal(store.has('circleup_pkce_txn'), false);
});
