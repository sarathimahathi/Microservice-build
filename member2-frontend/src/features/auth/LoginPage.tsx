import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import circleUpMark from '@/assets/circleup-mark.svg';
import { ThemeToggle } from '@/components/ui/ThemeToggle';
import { useAuth } from '@/features/auth/AuthContext';
import {
  DEV_USER_OPTIONS,
  getAllowedPersonasForUser,
  resolveSafePostLoginPath,
  validateDevLoginSelection,
  type DevPersona,
  type DevUserId,
} from '@/features/auth/authSession';
import { API_CONFIG, AUTH_CONFIG } from '@/services/api/config';
import { ApiClientError } from '@/types/api';

interface LocationState {
  from?: string;
}

export function LoginPage() {
  const {
    authMode,
    session,
    isAuthenticated,
    isSigningIn,
    authNotice,
    signIn,
    startKeycloakSignIn,
    completeKeycloakSignIn,
    clearAuthNotice,
  } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();

  const userSelectId = useId();
  const personaSelectId = useId();
  const handledCallbackSearchRef = useRef<string | null>(null);

  const [selectedUserId, setSelectedUserId] = useState<DevUserId>('dev-user-alice');
  const [selectedPersona, setSelectedPersona] = useState<DevPersona>('USER');
  const [formError, setFormError] = useState<string | null>(null);

  const intendedFrom = (location.state as LocationState | null)?.from;

  useEffect(() => {
    if (authMode !== 'keycloak' || isAuthenticated) {
      return;
    }
    const params = new URLSearchParams(location.search);
    if (!params.has('code') && !params.has('error')) {
      return;
    }
    if (handledCallbackSearchRef.current === location.search) {
      return;
    }
    handledCallbackSearchRef.current = location.search;

    void completeKeycloakSignIn(location.search)
      .then((result) => {
        if (result) {
          const destination = resolveSafePostLoginPath(
            result.returnTo ?? intendedFrom,
            result.session.roles,
          );
          navigate(destination, { replace: true });
        }
      })
      .catch((error) => {
        setFormError(error instanceof Error ? error.message : 'Keycloak login failed.');
        navigate('/login', { replace: true });
      });
  }, [authMode, isAuthenticated, location.search, completeKeycloakSignIn, intendedFrom, navigate]);

  if (isAuthenticated && session) {
    const redirectTarget = resolveSafePostLoginPath(intendedFrom, session.roles);
    return <Navigate to={redirectTarget} replace />;
  }

  const allowedPersonas = getAllowedPersonasForUser(selectedUserId);
  const selectedUserInfo = DEV_USER_OPTIONS.find((item) => item.userId === selectedUserId);

  const handleUserChange = (nextUserId: DevUserId) => {
    setSelectedUserId(nextUserId);
    setFormError(null);
    clearAuthNotice();
    const nextAllowed = getAllowedPersonasForUser(nextUserId);
    if (!nextAllowed.includes(selectedPersona)) {
      setSelectedPersona(nextAllowed[0] ?? 'USER');
    }
  };

  const handleMockSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (isSigningIn) {
      return;
    }

    const validation = validateDevLoginSelection(selectedUserId, selectedPersona);
    if (!validation.value) {
      setFormError(validation.error ?? 'Invalid development login selection.');
      return;
    }

    setFormError(null);
    clearAuthNotice();

    try {
      const established = await signIn(validation.value);
      if (established) {
        const destination = resolveSafePostLoginPath(intendedFrom, established.roles);
        navigate(destination, { replace: true });
      }
    } catch (error) {
      if (error instanceof ApiClientError) {
        if (error.status === 429) {
          setFormError('Token issuer rate limit reached (HTTP 429). Wait briefly and try again.');
        } else if (error.kind === 'network' || error.kind === 'timeout') {
          setFormError(
            `${error.message} Ensure APISIX and the development compose override (compose.dev-mocks.yaml) are running.`,
          );
        } else {
          setFormError(error.message || `Development login failed (HTTP ${error.status}).`);
        }
      } else {
        setFormError(error instanceof Error ? error.message : 'Unable to establish session.');
      }
    }
  };

  const handleKeycloakLogin = async () => {
    if (isSigningIn) {
      return;
    }
    setFormError(null);
    clearAuthNotice();
    try {
      await startKeycloakSignIn(intendedFrom);
    } catch (error) {
      setFormError(error instanceof Error ? error.message : 'Unable to start Keycloak login.');
    }
  };

  const isKeycloakMode = authMode === 'keycloak';
  const authReady = API_CONFIG.isConfigured && AUTH_CONFIG.isConfigured;

  return (
    <main className="auth-shell">
      <section className="card auth-card" aria-labelledby="login-heading">
        <div className="auth-header-row cu-auth-top-bar">
          <div className="auth-header-row" style={{ marginBlockEnd: 0 }}>
            <img src={circleUpMark} alt="" width={36} height={36} />
            <div>
              <h1 id="login-heading" className="auth-heading">
                Sign in to CircleUp
              </h1>
              <p className="auth-subheading">
                Collaborative group expenses, settlements, and shared media
              </p>
            </div>
          </div>
          <ThemeToggle compact />
        </div>

        {authNotice ? (
          <div className="alert alert-danger" role="alert">
            {authNotice}
          </div>
        ) : null}

        {!AUTH_CONFIG.isConfigured && AUTH_CONFIG.configError ? (
          <div className="alert alert-danger" role="alert">
            {AUTH_CONFIG.configError}
          </div>
        ) : null}

        {isKeycloakMode ? (
          <div className="stacked-form">
            <div className="notice">
              <p className="notice-text">
                Sign in with your CircleUp Keycloak account (PKCE S256, realm{' '}
                <code>{AUTH_CONFIG.realm || 'unconfigured'}</code>, client{' '}
                <code>{AUTH_CONFIG.clientId || 'unconfigured'}</code>).
              </p>
            </div>

            {formError ? (
              <div className="alert alert-danger" role="alert">
                {formError}
              </div>
            ) : null}

            <div className="form-actions">
              <button
                type="button"
                className="btn btn-primary"
                disabled={isSigningIn || !authReady}
                onClick={() => {
                  void handleKeycloakLogin();
                }}
              >
                {isSigningIn ? 'Signing In with Keycloak...' : 'Sign in with Keycloak'}
              </button>
            </div>
          </div>
        ) : (
          <>
            <form className="stacked-form" onSubmit={handleMockSubmit} noValidate>
              <div className="field-group">
                <label htmlFor={userSelectId}>Select Account</label>
                <select
                  id={userSelectId}
                  name="userId"
                  value={selectedUserId}
                  disabled={isSigningIn || !API_CONFIG.isConfigured}
                  onChange={(event) => handleUserChange(event.target.value as DevUserId)}
                >
                  {DEV_USER_OPTIONS.map((option) => (
                    <option key={option.userId} value={option.userId}>
                      {option.label}
                    </option>
                  ))}
                </select>
                {selectedUserInfo ? <span className="field-help">{selectedUserInfo.description}</span> : null}
              </div>

              <div className="field-group">
                <label htmlFor={personaSelectId}>Workspace Role</label>
                <select
                  id={personaSelectId}
                  name="persona"
                  value={selectedPersona}
                  disabled={isSigningIn || !API_CONFIG.isConfigured}
                  onChange={(event) => {
                    setSelectedPersona(event.target.value as DevPersona);
                    setFormError(null);
                  }}
                >
                  {allowedPersonas.map((persona) => (
                    <option key={persona} value={persona}>
                      {persona}
                    </option>
                  ))}
                </select>
              </div>

              {formError ? (
                <div className="alert alert-danger" role="alert">
                  {formError}
                </div>
              ) : null}

              <div className="form-actions">
                <button
                  type="submit"
                  className="btn btn-primary"
                  disabled={isSigningIn || !API_CONFIG.isConfigured}
                >
                  {isSigningIn ? 'Signing In...' : 'Continue to CircleUp'}
                </button>
              </div>
            </form>

            <details className="cu-advanced-disclosure">
              <summary>Developer Authentication &amp; Demo Accounts</summary>
              <div className="notice" style={{ marginBottom: '0.85rem' }}>
                <p className="notice-text">
                  Development-only RS256 token issuer via <code>{API_CONFIG.baseUrl ?? 'VITE_API_BASE_URL unset'}</code>. Tokens stay strictly in memory.
                </p>
              </div>
              <dl className="meta-list">
                <div className="meta-row">
                  <dt>Alice (<code>dev-user-alice</code>)</dt>
                  <dd>USER (circle-member) / ADMIN (circle-admin) · Primary &amp; Photos-Disabled groups</dd>
                </div>
                <div className="meta-row">
                  <dt>Bob (<code>dev-user-bob</code>)</dt>
                  <dd>USER (circle-member) · Primary Demo Group</dd>
                </div>
                <div className="meta-row">
                  <dt>Carol (<code>dev-user-carol</code>)</dt>
                  <dd>USER (circle-member) / ADMIN (circle-admin) · Photos-Disabled Demo Group</dd>
                </div>
                <div className="meta-row">
                  <dt>Outsider (<code>dev-user-outsider</code>)</dt>
                  <dd>USER (circle-member) · No group memberships (403 boundary check)</dd>
                </div>
              </dl>
            </details>
          </>
        )}
      </section>
    </main>
  );
}
