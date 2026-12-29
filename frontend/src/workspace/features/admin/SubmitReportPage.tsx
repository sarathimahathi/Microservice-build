import { Link, useSearchParams } from 'react-router-dom';
import { Badge } from '../../components/ui/Badge';
import { TARGET_TYPES } from './adminValidation';
import { SubmitReportPanel } from './SubmitReportPanel';
import { useAuth } from '../auth/AuthContext';
import { buildGroupRouteWithQuery } from '../groups/groupWorkspaceState';
import { useGroupWorkspace } from '../groups/GroupWorkspaceContext';
import type { TargetType } from '../../types/admin';

function parseTargetTypeParam(raw: string | null): TargetType | '' {
  const normalized = (raw ?? '').trim().toUpperCase();
  return (TARGET_TYPES as readonly string[]).includes(normalized)
    ? (normalized as TargetType)
    : '';
}

export function SubmitReportPage() {
  const { hasAnyRole } = useAuth();
  const { activeGroupId } = useGroupWorkspace();
  const [searchParams] = useSearchParams();
  const canModerate = hasAnyRole(['ADMIN', 'MODERATOR']);

  const initialTargetType = parseTargetTypeParam(searchParams.get('targetType'));
  const initialTargetId = (searchParams.get('targetId') ?? '').trim();
  const initialTargetOwnerId = (searchParams.get('targetOwnerId') ?? '').trim();

  return (
    <div className="dashboard-stack">
      <section className="wa-section-banner">
        <div className="wa-section-banner-copy">
          <div className="wa-section-kicker-row">
            <h1 className="wa-section-title">Report Content</h1>
            <Badge tone="info">Trust &amp; Safety</Badge>
          </div>
          <p className="wa-section-subtitle">
            Flag suspected abuse, fraud, spam, or inappropriate content for review by LooPzyy
            moderators.
          </p>
        </div>

        <div className="page-actions-row">
          <Link
            to={buildGroupRouteWithQuery('/dashboard', activeGroupId)}
            className="btn btn-compact"
          >
            &larr; Close
          </Link>
          {canModerate ? (
            <Link to="/admin" className="btn btn-compact btn-primary">
              Moderation Queue
            </Link>
          ) : null}
        </div>
      </section>

      <SubmitReportPanel
        initialTargetType={initialTargetType}
        initialTargetId={initialTargetId}
        initialTargetOwnerId={initialTargetOwnerId}
      />
    </div>
  );
}
