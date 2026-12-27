import { ApiClientError } from '../../types/api';
import { normalizeBaseUrl } from '../../utils/env';

export interface ApiConfiguration {
  readonly baseUrl: string | null;
  readonly rawBaseUrl: string;
  readonly isConfigured: boolean;
  readonly defaultTimeoutMs: number;
}

export type AuthMode = 'mock' | 'keycloak';

export interface AuthConfiguration {
  readonly mode: AuthMode;
  readonly rawMode: string;
  readonly keycloakUrl: string | null;
  readonly realm: string;
  readonly clientId: string;
  readonly redirectUri: string | null;
  readonly issuer: string | null;
  readonly authorizationEndpoint: string | null;
  readonly tokenEndpoint: string | null;
  readonly logoutEndpoint: string | null;
  readonly isConfigured: boolean;
  readonly configError: string | null;
}

const DEFAULT_REQUEST_TIMEOUT_MS = 15_000;

export function readApiConfiguration(
  rawValue: string | undefined = import.meta.env?.VITE_API_BASE_URL,
): ApiConfiguration {
  const rawBaseUrl = (rawValue ?? '').trim();
  const baseUrl = normalizeBaseUrl(rawBaseUrl);
  return {
    baseUrl,
    rawBaseUrl,
    isConfigured: baseUrl !== null,
    defaultTimeoutMs: DEFAULT_REQUEST_TIMEOUT_MS,
  };
}

export function readAuthConfiguration(
  env: Record<string, string | undefined> = (import.meta.env ?? {}) as Record<string, string | undefined>,
  defaultOrigin?: string,
): AuthConfiguration {
  const rawMode = (env.VITE_AUTH_MODE ?? '').trim();
  const lowered = rawMode.toLowerCase();

  if (rawMode && lowered !== 'mock' && lowered !== 'keycloak') {
    return {
      mode: 'mock',
      rawMode,
      keycloakUrl: null,
      realm: '',
      clientId: '',
      redirectUri: null,
      issuer: null,
      authorizationEndpoint: null,
      tokenEndpoint: null,
      logoutEndpoint: null,
      isConfigured: false,
      configError: `Unsupported VITE_AUTH_MODE "${rawMode}". Expected "mock" or "keycloak".`,
    };
  }

  const mode: AuthMode = lowered === 'keycloak' ? 'keycloak' : 'mock';
  if (mode === 'mock') {
    return {
      mode: 'mock',
      rawMode: rawMode || 'mock',
      keycloakUrl: null,
      realm: '',
      clientId: '',
      redirectUri: null,
      issuer: null,
      authorizationEndpoint: null,
      tokenEndpoint: null,
      logoutEndpoint: null,
      isConfigured: true,
      configError: null,
    };
  }

  const keycloakUrl = normalizeBaseUrl((env.VITE_KEYCLOAK_URL ?? '').trim());
  const realm = (env.VITE_KEYCLOAK_REALM ?? '').trim();
  const clientId = (env.VITE_KEYCLOAK_CLIENT_ID ?? '').trim();
  const rawRedirect = (env.VITE_KEYCLOAK_REDIRECT_URI ?? '').trim();
  const resolvedOrigin =
    defaultOrigin ?? (typeof window !== 'undefined' ? window.location.origin : '');
  const redirectUri = rawRedirect
    ? normalizeBaseUrl(rawRedirect)
    : resolvedOrigin
      ? `${resolvedOrigin.replace(/\/+$/, '')}/login`
      : null;

  const missing: string[] = [];
  if (!keycloakUrl) missing.push('VITE_KEYCLOAK_URL');
  if (!realm) missing.push('VITE_KEYCLOAK_REALM');
  if (!clientId) missing.push('VITE_KEYCLOAK_CLIENT_ID');

  if (missing.length > 0) {
    return {
      mode: 'keycloak',
      rawMode: rawMode || 'keycloak',
      keycloakUrl,
      realm,
      clientId,
      redirectUri,
      issuer: null,
      authorizationEndpoint: null,
      tokenEndpoint: null,
      logoutEndpoint: null,
      isConfigured: false,
      configError: `Keycloak authentication requires ${missing.join(', ')} in member2-frontend/.env.`,
    };
  }

  const issuer = `${keycloakUrl}/realms/${encodeURIComponent(realm)}`;
  return {
    mode: 'keycloak',
    rawMode: rawMode || 'keycloak',
    keycloakUrl,
    realm,
    clientId,
    redirectUri,
    issuer,
    authorizationEndpoint: `${issuer}/protocol/openid-connect/auth`,
    tokenEndpoint: `${issuer}/protocol/openid-connect/token`,
    logoutEndpoint: `${issuer}/protocol/openid-connect/logout`,
    isConfigured: true,
    configError: null,
  };
}

export const API_CONFIG: ApiConfiguration = readApiConfiguration();
export const AUTH_CONFIG: AuthConfiguration = readAuthConfiguration();

export function buildGatewayUrl(path: string, baseUrl: string | null = API_CONFIG.baseUrl): string {
  if (!baseUrl) {
    throw new ApiClientError(
      'VITE_API_BASE_URL is not configured. Set it to the APISIX gateway URL in member2-frontend/.env.',
      0,
      {
        kind: 'config',
        code: 'GATEWAY_NOT_CONFIGURED',
        path,
      },
    );
  }
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  return `${baseUrl}${normalizedPath}`;
}
