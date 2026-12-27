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
import { authApi, configureApiAuthHandlers } from '@/services/api';

export interface AuthContextValue {
  session: AuthSession | null;
  isAuthenticated: boolean;
  isSigningIn: boolean;
  authNotice: string | null;
  suppressRedirectState: boolean;
  signIn: (request: DevTokenRequest) => Promise<AuthSession | null>;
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
 * Never persists Bearer JWTs to localStorage/sessionStorage and never holds private keys.
 */
export function AuthProvider({ children }: AuthProviderProps) {
  const [session, setSession] = useState<AuthSession | null>(null);
  const [isSigningIn, setIsSigningIn] = useState(false);
  const [authNotice, setAuthNotice] = useState<string | null>(null);
  const [suppressRedirectState, setSuppressRedirectState] = useState(false);

  const sessionRef = useRef<AuthSession | null>(null);
  const signInGuardRef = useRef(createSingleFlightGuard());

  const clearSessionState = useCallback(
    (notice: string | null = null, explicitSignOut: boolean = false) => {
      sessionRef.current = null;
      setSession(null);
      setAuthNotice(notice);
      setSuppressRedirectState(explicitSignOut);
    },
    [],
  );

  const signOut = useCallback(
    (notice?: string) => {
      clearSessionState(notice ?? null, notice === undefined);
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
          setSession(null);
          setAuthNotice('Development session expired. Sign in again to continue.');
          return null;
        }
        return current.accessToken;
      },
      onUnauthorized: () => {
        if (sessionRef.current !== null) {
          sessionRef.current = null;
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
      clearSessionState('Development session expired. Sign in again to continue.');
      return;
    }
    const timerId = window.setTimeout(() => {
      clearSessionState('Development session expired. Sign in again to continue.');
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
      session: isAuthenticated ? session : null,
      isAuthenticated,
      isSigningIn,
      authNotice,
      suppressRedirectState,
      signIn,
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
