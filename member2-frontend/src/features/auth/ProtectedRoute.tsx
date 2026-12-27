import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '@/features/auth/AuthContext';
import { isSessionActive, type AuthSession } from '@/features/auth/authSession';

export function resolveProtectedRouteRedirect(
  session: AuthSession | null,
  pathname: string,
  search: string,
  nowMs: number = Date.now(),
): {
  allow: boolean;
  redirectTo?: string;
  from?: string;
} {
  if (isSessionActive(session, nowMs)) {
    return { allow: true };
  }
  const params = new URLSearchParams(search.startsWith('?') ? search.slice(1) : search);
  if (pathname === '/' && (params.has('code') || params.has('error'))) {
    return {
      allow: false,
      redirectTo: `/login${search}`,
    };
  }
  const from = `${pathname}${search}`;
  return {
    allow: false,
    redirectTo: '/login',
    from,
  };
}

/**
 * Guards authenticated application routes and preserves the intended path across login redirect.
 */
export function ProtectedRoute() {
  const { session, suppressRedirectState } = useAuth();
  const location = useLocation();

  const decision = resolveProtectedRouteRedirect(session, location.pathname, location.search);
  if (!decision.allow) {
    return (
      <Navigate
        to={decision.redirectTo ?? '/login'}
        replace
        state={suppressRedirectState ? undefined : { from: decision.from }}
      />
    );
  }

  return <Outlet />;
}
