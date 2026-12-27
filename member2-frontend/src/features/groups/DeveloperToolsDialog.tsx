import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { Badge } from '@/components/ui/Badge';
import { useAuth } from '@/features/auth/AuthContext';
import { buildGroupRouteWithQuery } from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';
import { useGatewayHealth } from '@/hooks/useGatewayHealth';
import { API_CONFIG } from '@/services/api/config';

/**
 * Keeps developer/testing utilities (manual UUID group lookup, APISIX health check,
 * active JWT session claims) isolated out of the main user interface.
 */
export function DeveloperToolsDialog() {
  const { session } = useAuth();
  const {
    activeGroupId,
    isDevToolsOpen,
    setDevToolsOpen,
    openGroup,
    setMobilePane,
  } = useGroupWorkspace();
  const { state: gatewayState, checkGateway } = useGatewayHealth();
  const navigate = useNavigate();

  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const groupInputId = useId();

  const [groupInput, setGroupInput] = useState('');
  const [groupError, setGroupError] = useState<string | null>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) {
      return;
    }
    if (isDevToolsOpen && !dialog.open) {
      dialog.showModal();
    } else if (!isDevToolsOpen && dialog.open) {
      dialog.close();
    }
  }, [isDevToolsOpen]);

  const handleOpenByUuid = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const res = openGroup(groupInput);
    if (!res.ok) {
      setGroupError(res.error ?? 'Enter a valid Group ID.');
      return;
    }
    const normalized = groupInput.trim();
    setGroupInput('');
    setGroupError(null);
    setDevToolsOpen(false);
    setMobilePane('center');
    navigate(buildGroupRouteWithQuery('/dashboard', normalized));
  };

  return (
    <dialog
      ref={dialogRef}
      className="wa-modal-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        setDevToolsOpen(false);
      }}
    >
      <div className="wa-modal-header">
        <div>
          <h1 id={titleId} className="wa-modal-title">
            Developer &amp; Session Diagnostics
          </h1>
          <p className="wa-modal-subtitle">
            Local integration details, active JWT actor claims, and manual group ID testing
          </p>
        </div>
        <button
          type="button"
          className="btn btn-compact"
          onClick={() => setDevToolsOpen(false)}
          aria-label="Close developer diagnostics"
        >
          Close
        </button>
      </div>

      <div className="wa-modal-body stacked-form">
        <section className="wa-info-section">
          <div className="wa-info-section-head">
            <h3>Active Session &amp; Gateway</h3>
            {gatewayState.status === 'connected' ? (
              <Badge tone="success">Connected</Badge>
            ) : gatewayState.status === 'loading' ? (
              <Badge tone="info">Checking...</Badge>
            ) : (
              <Badge tone="danger">Disconnected</Badge>
            )}
          </div>
          <dl className="meta-list">
            <div className="meta-row">
              <dt>Actor</dt>
              <dd>{session?.userId ?? 'Unauthenticated'}</dd>
            </div>
            <div className="meta-row">
              <dt>Roles</dt>
              <dd>{session?.roles.join(', ') || 'None'}</dd>
            </div>
            <div className="meta-row">
              <dt>Active Group ID</dt>
              <dd>{activeGroupId || 'None'}</dd>
            </div>
            <div className="meta-row">
              <dt>Gateway Base URL</dt>
              <dd>{API_CONFIG.baseUrl ?? 'VITE_API_BASE_URL unset'}</dd>
            </div>
          </dl>
          <div className="form-actions">
            <button
              type="button"
              className="btn btn-compact"
              onClick={() => void checkGateway()}
              disabled={gatewayState.status === 'loading'}
            >
              Recheck Gateway
            </button>
          </div>
        </section>

        <section className="wa-info-section">
          <div className="wa-info-section-head">
            <h3>Open Group by ID (RBAC Boundary Testing)</h3>
          </div>
          <p className="wa-info-muted">
            Useful for testing unauthorized HTTP 403 group boundaries with ungrouped accounts or
            standalone backend testing.
          </p>
          <form className="stacked-form" onSubmit={handleOpenByUuid} noValidate>
            <div className="field-group">
              <label htmlFor={groupInputId}>Group ID / UUID</label>
              <div className="wa-input-with-chip">
                <input
                  id={groupInputId}
                  type="text"
                  value={groupInput}
                  maxLength={100}
                  autoCorrect="off"
                  autoCapitalize="none"
                  spellCheck={false}
                  placeholder="e.g., 11111111-1111-4111-8111-000000000001"
                  aria-invalid={groupError ? 'true' : undefined}
                  onChange={(e) => {
                    setGroupInput(e.target.value);
                    if (groupError) {
                      setGroupError(null);
                    }
                  }}
                />
                <button type="submit" className="btn btn-primary btn-compact">
                  Open
                </button>
              </div>
              {groupError ? (
                <span className="field-error" role="alert">
                  {groupError}
                </span>
              ) : null}
            </div>
          </form>
        </section>
      </div>
    </dialog>
  );
}
