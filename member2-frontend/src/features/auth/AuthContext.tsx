import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { createSingleFlightGuard } from '@/features/admin/adminValidation';
import {
  buildAuthSessionFromTokenResponse,
  isSessionActive,
  sessionHasAnyRole,
  sessionHasRole,
  type AuthSession,
  type DevPersona,
  type DevTokenRequest,
} from '@/features/auth/authSession';
import {
  buildKeycloakLogoutUrl,
  completeKeycloakCallback,
  startKeycloakLogin,
} from '@/features/auth/keycloakPkce';
import { authApi, configureApiAuthHandlers } from '@/services/api';
import { AUTH_CONFIG, type AuthMode } from '@/services/api/config';

export interface AuthContextValue {
  authMode: AuthMode;
  session: AuthSession | null;
  isAuthenticated: boolean;
  isSigningIn: boolean;
  authNotice: string | null;
  suppressRedirectState: boolean;
  signIn: (request: DevTokenRequest) => Promise<AuthSession | null>;
  startKeycloakSignIn: (returnTo?: string) => Promise<void>;
  completeKeycloakSignIn: (search: string) => Promise<{
    session: AuthSession;
    returnTo?: string;
  } | null>;
  signOut: (notice?: string) => void;
  clearAuthNotice: () => void;
  hasRole: (role: DevPersona) => boolean;
  hasAnyRole: (roles: readonly DevPersona[]) => boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

interface AuthProviderProps {
  children: ReactNode;
}

/**
 * In-memory authentication session provider for CircleUp.
 * Supports mock dev-token login (standalone) and Keycloak PKCE S256 (team mode)
 * controlled by VITE_AUTH_MODE without persisting Bearer JWTs to browser storage.
 */
export function AuthProvider({ children }: AuthProviderProps) {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [isSigningIn, setIsSigningIn] = useState(false);
  const [authNotice, setAuthNotice] = useState<string | null>(null);
  const [suppressRedirectState, setSuppressRedirectState] = useState(false);

  const sessionRef = useRef<AuthSession | null>(null);
  const idTokenRef = useRef<string | null>(null);
  const signInGuardRef = useRef(createSingleFlightGuard());

  const clearSessionState = useCallback(
    (notice: string | null = null, explicitSignOut: boolean = false) => {
      sessionRef.current = null;
      idTokenRef.current = null;
      setSession(null);
      setAuthNotice(notice);
      setSuppressRedirectState(explicitSignOut);
    },
    [],
  );

  const signOut = useCallback(
    (notice?: string) => {
      const currentIdToken = idTokenRef.current;
      clearSessionState(notice ?? null, notice === undefined);
      if (AUTH_CONFIG.mode === 'keycloak' && notice === undefined && typeof window !== 'undefined') {
        const logoutUrl = buildKeycloakLogoutUrl(AUTH_CONFIG, currentIdToken);
        if (logoutUrl) {
          window.location.assign(logoutUrl);
        }
      }
    },
    [clearSessionState],
  );

  const clearAuthNotice = useCallback(() => {
    setAuthNotice(null);
  }, []);

  // Register synchronous token lookup & 401 cleanup handlers with the shared APISIX client.
  useEffect(() => {
    configureApiAuthHandlers({
      getAccessToken: () => {
        const current = sessionRef.current;
        if (!current) {
          return null;
        }
        if (!isSessionActive(current)) {
          sessionRef.current = null;
          idTokenRef.current = null;
          setSession(null);
          setAuthNotice('Session expired. Sign in again to continue.');
          return null;
        }
        return current.accessToken;
      },
      onUnauthorized: () => {
        if (sessionRef.current !== null) {
          sessionRef.current = null;
          idTokenRef.current = null;
          setSession(null);
          setAuthNotice(
            'Your session expired or was rejected by backend verification (HTTP 401). Sign in again.',
          );
        }
      },
    });

    return () => {
      configureApiAuthHandlers(null);
    };
  }, []);

  // Schedule deterministic timer cleanup when the active token's exp timestamp arrives.
  useEffect(() => {
    if (!session) {
      return;
    }
    const remainingMs = session.expiresAtMs - Date.now();
    if (remainingMs <= 0) {
      clearSessionState('Session expired. Sign in again to continue.');
      return;
    }
    const timerId = window.setTimeout(() => {
      clearSessionState('Session expired. Sign in again to continue.');
    }, remainingMs);

    return () => window.clearTimeout(timerId);
  }, [session, clearSessionState]);

  const signIn = useCallback(async (request: DevTokenRequest): Promise<AuthSession | null> => {
    if (signInGuardRef.current.isRunning()) {
      return null;
    }

    setIsSigningIn(true);
    try {
      const outcome = await signInGuardRef.current.run(async () => {
        const response = await authApi.issueDevToken(request);
        const nextSession = buildAuthSessionFromTokenResponse(response);
        sessionRef.current = nextSession;
        idTokenRef.current = null;
        setSession(nextSession);
        setAuthNotice(null);
        setSuppressRedirectState(false);
        return nextSession;
      });
      return outcome.executed ? (outcome.result ?? null) : null;
    } finally {
      setIsSigningIn(false);
    }
  }, []);

  const startKeycloakSignIn = useCallback(async (returnTo?: string): Promise<void> => {
    if (signInGuardRef.current.isRunning()) {
      return;
    }
    setIsSigningIn(true);
    try {
      await startKeycloakLogin(AUTH_CONFIG, { returnTo });
    } finally {
      setIsSigningIn(false);
    }
  }, []);

  const completeKeycloakSignIn = useCallback(
    async (
      search: string,
    ): Promise<{ session: AuthSession; returnTo?: string } | null> => {
      if (signInGuardRef.current.isRunning()) {
        return null;
      }

      setIsSigningIn(true);
      try {
        const outcome = await signInGuardRef.current.run(async () => {
          const result = await completeKeycloakCallback(search, AUTH_CONFIG);
          sessionRef.current = result.session;
          idTokenRef.current = result.idToken ?? null;
          setSession(result.session);
          setAuthNotice(null);
          setSuppressRedirectState(false);
          return {
            session: result.session,
            returnTo: result.returnTo,
          };
        });
        return outcome.executed ? (outcome.result ?? null) : null;
      } finally {
        setIsSigningIn(false);
      }
    },
    [],
  );

  const isAuthenticated = isSessionActive(session);

  const hasRole = useCallback(
    (role: DevPersona) => sessionHasRole(session, role),
    [session],
  );

  const hasAnyRole = useCallback(
    (roles: readonly DevPersona[]) => sessionHasAnyRole(session, roles),
    [session],
  );

  const value = useMemo<AuthContextValue>(
    () => ({
      authMode: AUTH_CONFIG.mode,
      session: isAuthenticated ? session : null,
      isAuthenticated,
      isSigningIn,
      authNotice,
      suppressRedirectState,
      signIn,
      startKeycloakSignIn,
      completeKeycloakSignIn,
      signOut,
      clearAuthNotice,
      hasRole,
      hasAnyRole,
    }),
    [
      session,
      isAuthenticated,
      isSigningIn,
      authNotice,
      suppressRedirectState,
      signIn,
      startKeycloakSignIn,
      completeKeycloakSignIn,
      signOut,
      clearAuthNotice,
      hasRole,
      hasAnyRole,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider.');
  }
  return ctx;
}
