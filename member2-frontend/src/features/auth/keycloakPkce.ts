import {
  buildAuthSessionFromKeycloakTokenResponse,
  type AuthSession,
  type KeycloakTokenResponse,
} from '@/features/auth/authSession';
import type { AuthConfiguration } from '@/services/api/config';

const PKCE_TRANSACTION_KEY = 'circleup_pkce_txn';
const PKCE_TXN_MAX_AGE_MS = 15 * 60 * 1000;

export interface PkceTransaction {
  readonly codeVerifier: string;
  readonly state: string;
  readonly redirectUri: string;
  readonly returnTo?: string;
  readonly createdAtMs: number;
}

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export function encodeBase64Url(bytes: Uint8Array): string {
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  const base64 =
    typeof globalThis.btoa === 'function'
      ? globalThis.btoa(binary)
      : (
          globalThis as {
            Buffer?: { from(input: Uint8Array): { toString(enc: string): string } };
          }
        ).Buffer!.from(bytes).toString('base64');
  return base64.replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function randomBase64Url(byteLength: number): string {
  const bytes = new Uint8Array(byteLength);
  globalThis.crypto.getRandomValues(bytes);
  return encodeBase64Url(bytes);
}

export async function generatePkcePair(): Promise<{
  codeVerifier: string;
  codeChallenge: string;
}> {
  const codeVerifier = randomBase64Url(48);
  const digest = await globalThis.crypto.subtle.digest(
    'SHA-256',
    new TextEncoder().encode(codeVerifier),
  );
  const codeChallenge = encodeBase64Url(new Uint8Array(digest));
  return { codeVerifier, codeChallenge };
}

export function buildKeycloakAuthorizeUrl(
  authConfig: AuthConfiguration,
  params: {
    codeChallenge: string;
    state: string;
    redirectUri: string;
  },
): string {
  if (!authConfig.isConfigured || !authConfig.authorizationEndpoint) {
    throw new Error(authConfig.configError ?? 'Keycloak login is not configured.');
  }
  const url = new URL(authConfig.authorizationEndpoint);
  url.searchParams.set('client_id', authConfig.clientId);
  url.searchParams.set('redirect_uri', params.redirectUri);
  url.searchParams.set('response_type', 'code');
  url.searchParams.set('scope', 'openid profile email');
  url.searchParams.set('code_challenge', params.codeChallenge);
  url.searchParams.set('code_challenge_method', 'S256');
  url.searchParams.set('state', params.state);
  return url.toString();
}

export function buildKeycloakLogoutUrl(
  authConfig: AuthConfiguration,
  idToken?: string | null,
): string | null {
  if (!authConfig.isConfigured || !authConfig.logoutEndpoint || !authConfig.redirectUri) {
    return null;
  }
  const url = new URL(authConfig.logoutEndpoint);
  url.searchParams.set('client_id', authConfig.clientId);
  url.searchParams.set('post_logout_redirect_uri', authConfig.redirectUri);
  if (idToken && idToken.trim()) {
    url.searchParams.set('id_token_hint', idToken.trim());
  }
  return url.toString();
}

export async function startKeycloakLogin(
  authConfig: AuthConfiguration,
  options?: {
    returnTo?: string;
    storage?: StorageLike;
    navigateFn?: (url: string) => void;
    nowMs?: number;
  },
): Promise<string> {
  if (!authConfig.isConfigured || !authConfig.authorizationEndpoint || !authConfig.redirectUri) {
    throw new Error(authConfig.configError ?? 'Keycloak login is not configured.');
  }
  const storage = options?.storage ?? window.sessionStorage;
  const { codeVerifier, codeChallenge } = await generatePkcePair();
  const state = randomBase64Url(24);
  const txn: PkceTransaction = {
    codeVerifier,
    state,
    redirectUri: authConfig.redirectUri,
    returnTo: options?.returnTo,
    createdAtMs: options?.nowMs ?? Date.now(),
  };
  storage.setItem(PKCE_TRANSACTION_KEY, JSON.stringify(txn));

  const authorizeUrl = buildKeycloakAuthorizeUrl(authConfig, {
    codeChallenge,
    state,
    redirectUri: authConfig.redirectUri,
  });

  if (options?.navigateFn) {
    options.navigateFn(authorizeUrl);
  } else if (typeof window !== 'undefined') {
    window.location.assign(authorizeUrl);
  }
  return authorizeUrl;
}

export async function completeKeycloakCallback(
  search: string,
  authConfig: AuthConfiguration,
  options?: {
    storage?: StorageLike;
    fetchImpl?: typeof fetch;
    nowMs?: number;
  },
): Promise<{
  session: AuthSession;
  idToken?: string;
  returnTo?: string;
}> {
  if (!authConfig.isConfigured || !authConfig.tokenEndpoint) {
    throw new Error(authConfig.configError ?? 'Keycloak login is not configured.');
  }

  const storage = options?.storage ?? window.sessionStorage;
  const fetchImpl = options?.fetchImpl ?? globalThis.fetch;
  const nowMs = options?.nowMs ?? Date.now();

  const params = new URLSearchParams(search.startsWith('?') ? search.slice(1) : search);
  const errorParam = params.get('error');
  if (errorParam) {
    storage.removeItem(PKCE_TRANSACTION_KEY);
    const description = params.get('error_description');
    throw new Error(description ? `${errorParam}: ${description}` : `Keycloak login failed: ${errorParam}`);
  }

  const code = params.get('code')?.trim() ?? '';
  const state = params.get('state')?.trim() ?? '';
  if (!code || !state) {
    throw new Error('Keycloak callback is missing authorization code or state.');
  }

  const rawTxn = storage.getItem(PKCE_TRANSACTION_KEY);
  storage.removeItem(PKCE_TRANSACTION_KEY);
  if (!rawTxn) {
    throw new Error('Keycloak login session expired or was not initiated from this tab. Please sign in again.');
  }

  let txn: PkceTransaction;
  try {
    txn = JSON.parse(rawTxn) as PkceTransaction;
  } catch {
    throw new Error('Keycloak PKCE transaction state is corrupted. Please sign in again.');
  }

  if (!txn || txn.state !== state || !txn.codeVerifier || !txn.redirectUri) {
    throw new Error('Keycloak login state mismatch. Please sign in again.');
  }
  if (nowMs - txn.createdAtMs > PKCE_TXN_MAX_AGE_MS) {
    throw new Error('Keycloak login attempt timed out. Please sign in again.');
  }

  const body = new URLSearchParams({
    grant_type: 'authorization_code',
    client_id: authConfig.clientId,
    code,
    redirect_uri: txn.redirectUri,
    code_verifier: txn.codeVerifier,
  });

  const response = await fetchImpl(authConfig.tokenEndpoint, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
    },
    body: body.toString(),
  });

  if (!response.ok) {
    throw new Error(`Keycloak token exchange failed (HTTP ${response.status}).`);
  }

  const tokenPayload = (await response.json()) as KeycloakTokenResponse;
  const session = buildAuthSessionFromKeycloakTokenResponse(tokenPayload, nowMs);
  return {
    session,
    idToken: typeof tokenPayload.id_token === 'string' ? tokenPayload.id_token : undefined,
    returnTo: txn.returnTo,
  };
}
