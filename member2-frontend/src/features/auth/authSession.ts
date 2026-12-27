export type DevPersona = 'USER' | 'MODERATOR' | 'ADMIN';

export type DevUserId =
  | 'dev-user-alice'
  | 'dev-user-bob'
  | 'dev-user-carol'
  | 'dev-user-outsider';

export interface DevUserOption {
  readonly userId: DevUserId;
  readonly label: string;
  readonly description: string;
  readonly allowedPersonas: readonly DevPersona[];
}

export interface DevTokenRequest {
  userId: DevUserId;
  persona: DevPersona;
}

export interface DevTokenResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  user: {
    sub: string;
    roles: string[];
  };
}

export interface KeycloakTokenResponse {
  access_token: string;
  token_type?: string;
  expires_in?: number;
  id_token?: string;
}

export interface AuthSession {
  accessToken: string;
  userId: string;
  roles: readonly string[];
  expiresAtMs: number;
  expiresAtIso: string;
}

export const DEV_USER_OPTIONS: readonly DevUserOption[] = [
  {
    userId: 'dev-user-alice',
    label: 'Alice (dev-user-alice)',
    description: 'Group owner & member (shared group). Eligible for USER (circle-member), ADMIN (circle-admin).',
    allowedPersonas: ['USER', 'ADMIN'],
  },
  {
    userId: 'dev-user-bob',
    label: 'Bob (dev-user-bob)',
    description: 'Group member (shared group). Eligible for USER (circle-member).',
    allowedPersonas: ['USER'],
  },
  {
    userId: 'dev-user-carol',
    label: 'Carol (dev-user-carol)',
    description: 'Non-member of primary group; member of photos-disabled group. Eligible for USER, ADMIN.',
    allowedPersonas: ['USER', 'ADMIN'],
  },
  {
    userId: 'dev-user-outsider',
    label: 'Outsider (dev-user-outsider)',
    description: 'Authenticated non-member across sample groups. Eligible for USER only.',
    allowedPersonas: ['USER'],
  },
];

export const DEV_PERSONA_OPTIONS: readonly DevPersona[] = ['USER', 'ADMIN'];

export function getAllowedPersonasForUser(userId: string): readonly DevPersona[] {
  const match = DEV_USER_OPTIONS.find((item) => item.userId === userId);
  return match ? match.allowedPersonas : [];
}

export function validateDevLoginSelection(userId: string, persona: string): {
  value?: DevTokenRequest;
  error?: string;
} {
  const normalizedUser = userId.trim();
  const userOption = DEV_USER_OPTIONS.find((item) => item.userId === normalizedUser);
  if (!userOption) {
    return { error: 'Select a supported synthetic development user.' };
  }

  const normalizedPersona = persona.trim().toUpperCase() as DevPersona;
  if (!DEV_PERSONA_OPTIONS.includes(normalizedPersona)) {
    return { error: 'Select a supported persona (USER, ADMIN).' };
  }

  if (!userOption.allowedPersonas.includes(normalizedPersona)) {
    return {
      error: `${userOption.userId} is not permitted for persona ${normalizedPersona}.`,
    };
  }

  return {
    value: {
      userId: userOption.userId,
      persona: normalizedPersona,
    },
  };
}

function decodeBase64UrlUtf8(segment: string): string {
  const padded = segment.replace(/-/g, '+').replace(/_/g, '/');
  const padLen = (4 - (padded.length % 4)) % 4;
  const base64 = `${padded}${'='.repeat(padLen)}`;

  if (typeof globalThis.atob === 'function') {
    const binary = globalThis.atob(base64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i += 1) {
      bytes[i] = binary.charCodeAt(i);
    }
    return new TextDecoder().decode(bytes);
  }

  const nodeBuffer = (
    globalThis as { Buffer?: { from(input: string, encoding: string): { toString(enc: string): string } } }
  ).Buffer;
  if (nodeBuffer) {
    return nodeBuffer.from(base64, 'base64').toString('utf8');
  }

  throw new Error('Base64 decoding is unavailable in this runtime.');
}

export function normalizeRoleClaims(rawRoles: readonly string[]): string[] {
  const normalized = new Set<string>();
  for (const raw of rawRoles) {
    const cleaned = raw.trim().replace(/^ROLE_/i, '').toUpperCase();
    if (!cleaned) {
      continue;
    }
    normalized.add(cleaned);
    if (cleaned === 'CIRCLE-ADMIN') {
      normalized.add('ADMIN');
    } else if (cleaned === 'CIRCLE-MEMBER') {
      normalized.add('USER');
    }
  }
  return Array.from(normalized);
}

/**
 * Decodes JWT payload claims strictly for client UI display and expiry scheduling.
 * Never treats client decoding as cryptographic signature verification.
 */
export function decodeJwtPayloadForDisplay(token: string): {
  sub?: string;
  roles?: string[];
  expSeconds?: number;
} | null {
  const parts = token.split('.');
  if (parts.length !== 3 || !parts[1]) {
    return null;
  }
  try {
    const decodedJson = decodeBase64UrlUtf8(parts[1]);
    const parsed = JSON.parse(decodedJson) as Record<string, unknown>;
    if (!parsed || typeof parsed !== 'object') {
      return null;
    }

    const sub = typeof parsed.sub === 'string' && parsed.sub.trim() ? parsed.sub.trim() : undefined;
    const expSeconds =
      typeof parsed.exp === 'number' && Number.isFinite(parsed.exp) ? parsed.exp : undefined;

    let roles: string[] | undefined;
    if (Array.isArray(parsed.roles)) {
      roles = parsed.roles
        .filter((item): item is string => typeof item === 'string' && item.trim().length > 0)
        .map((item) => item.trim().toUpperCase());
    } else if (typeof parsed.roles === 'string' && parsed.roles.trim()) {
      roles = parsed.roles
        .trim()
        .split(/[\s,]+/)
        .filter(Boolean)
        .map((item) => item.toUpperCase());
    }

    return { sub, roles, expSeconds };
  } catch {
    return null;
  }
}

export function buildAuthSessionFromAccessToken(
  rawAccessToken: string,
  expiresInSeconds?: number,
  fallbackUserId?: string,
  fallbackRoles?: readonly string[],
  nowMs: number = Date.now(),
): AuthSession {
  const accessToken = rawAccessToken?.trim() ?? '';
  if (!accessToken) {
    throw new Error('Token issuer returned an empty accessToken.');
  }

  const decoded = decodeJwtPayloadForDisplay(accessToken);
  const userId = decoded?.sub ?? fallbackUserId?.trim() ?? '';
  if (!userId) {
    throw new Error('Token response did not include a valid subject (sub).');
  }

  const rawRoles = decoded?.roles ?? fallbackRoles ?? [];
  const normalizedRoles = normalizeRoleClaims(rawRoles);

  const ttlSeconds =
    typeof expiresInSeconds === 'number' && Number.isFinite(expiresInSeconds)
      ? Math.max(1, expiresInSeconds)
      : 300;
  const expiresAtMs =
    decoded?.expSeconds !== undefined ? decoded.expSeconds * 1000 : nowMs + ttlSeconds * 1000;

  if (expiresAtMs <= nowMs) {
    throw new Error('Issued token is already expired.');
  }

  return {
    accessToken,
    userId,
    roles: normalizedRoles,
    expiresAtMs,
    expiresAtIso: new Date(expiresAtMs).toISOString(),
  };
}

export function buildAuthSessionFromTokenResponse(
  response: DevTokenResponse,
  nowMs: number = Date.now(),
): AuthSession {
  return buildAuthSessionFromAccessToken(
    response.accessToken,
    response.expiresIn,
    response.user?.sub,
    response.user?.roles,
    nowMs,
  );
}

export function buildAuthSessionFromKeycloakTokenResponse(
  response: KeycloakTokenResponse,
  nowMs: number = Date.now(),
): AuthSession {
  return buildAuthSessionFromAccessToken(
    response.access_token,
    response.expires_in,
    undefined,
    undefined,
    nowMs,
  );
}

export function isSessionActive(
  session: AuthSession | null,
  nowMs: number = Date.now(),
): boolean {
  return session !== null && session.accessToken.trim().length > 0 && session.expiresAtMs > nowMs;
}

export function sessionHasRole(session: AuthSession | null, role: DevPersona): boolean {
  if (!isSessionActive(session) || !session) {
    return false;
  }
  return session.roles.includes(role);
}

export function sessionHasAnyRole(
  session: AuthSession | null,
  allowedRoles: readonly DevPersona[],
): boolean {
  if (!isSessionActive(session) || !session) {
    return false;
  }
  return allowedRoles.some((role) => session.roles.includes(role));
}

export function resolveSafePostLoginPath(
  candidatePath: unknown,
  roles: readonly string[],
): string {
  const canAccessAdmin = roles.includes('ADMIN') || roles.includes('MODERATOR');
  if (
    typeof candidatePath === 'string' &&
    candidatePath.startsWith('/') &&
    !candidatePath.startsWith('//') &&
    !candidatePath.startsWith('/login') &&
    (!candidatePath.startsWith('/admin') || canAccessAdmin)
  ) {
    return candidatePath;
  }
  if (canAccessAdmin) {
    return '/admin';
  }
  return '/dashboard';
}
