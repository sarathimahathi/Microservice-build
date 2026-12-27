import { Link } from 'react-router-dom';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Card } from '@/components/ui/Card';
import { PageHeader } from '@/components/ui/PageHeader';
import { PlaceholderNotice } from '@/components/ui/PlaceholderNotice';
import { buildGroupRouteWithQuery } from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';

export function GroupsPage() {
  const {
    activeGroupId,
    activeGroupDetails,
    activeGroupError,
    directoryGroups,
    directoryStatus,
    openGroup,
    refreshDirectory,
  } = useGroupWorkspace();

  return (
    <div className="dashboard-stack">
      <PageHeader
        title="Groups"
        description="Inspect your authorized CircleUp groups, member rosters, ownership roles, and group feature policies."
        actions={
          <button
            type="button"
            className="btn btn-compact"
            onClick={refreshDirectory}
            disabled={directoryStatus === 'loading'}
          >
            {directoryStatus === 'loading' ? 'Refreshing...' : 'Refresh Groups'}
          </button>
        }
      />

      {directoryStatus === 'unavailable' ? (
        <PlaceholderNotice
          moduleName="Groups"
          gatewayRoutes={[
            '/api/groups',
            '/api/groups/{groupId}',
            '/api/v1/groups/{groupId}/balances',
          ]}
          dependencyNote="Group directory listing is unavailable on the configured gateway; open a group manually by ID from the left rail or Dashboard."
        />
      ) : null}

      {directoryStatus === 'loading' ? (
        <div className="wa-skeleton-stack" aria-busy="true" aria-label="Loading authorized groups">
          {[1, 2].map((slot) => (
            <div key={slot} className="wa-skeleton-card">
              <div className="wa-skeleton-line wa-skeleton-line-short" />
              <div className="wa-skeleton-line wa-skeleton-line-long" />
            </div>
          ))}
        </div>
      ) : null}

      {directoryStatus === 'ready' && directoryGroups.length === 0 ? (
        <Card title="No Group Memberships">
          <div className="empty-state" role="status">
            <Badge tone="warning">0 Groups</Badge>
            <h3 className="empty-state-title">You are not a member of any CircleUp group</h3>
            <p className="empty-state-text">
              This demo account is intentionally ungrouped so unauthorized access boundaries (HTTP
              403) can be demonstrated. Enter a group ID in the left rail to test access enforcement.
            </p>
          </div>
        </Card>
      ) : null}

      {directoryGroups.length > 0 ? (
        <div className="card-grid">
          {directoryGroups.map((group) => {
            const isSelected = group.id === activeGroupId;
            return (
              <Card key={group.id}>
                <div className="wa-card-header-bar">
                  <div className="wa-rail-user-chip">
                    <Avatar label={group.name} size="md" kind="group" />
                    <div className="wa-group-row-body">
                      <h2 className="card-title" style={{ marginBottom: 0 }}>
                        {group.name}
                      </h2>
                      <span className="wa-group-row-sub">{group.id}</span>
                    </div>
                  </div>
                  <Badge tone={isSelected ? 'success' : 'info'}>
                    {isSelected ? 'Active' : `${group.members.length} members`}
                  </Badge>
                </div>

                {group.description ? <p className="card-body">{group.description}</p> : null}

                <div className="wa-summary-chips" style={{ marginTop: '0.75rem' }}>
                  <Badge tone={group.rules?.expenses === false ? 'warning' : 'success'}>
                    {group.rules?.expenses === false ? 'Expenses Disabled' : 'Expenses Enabled'}
                  </Badge>
                  <Badge tone={group.rules?.photos === false ? 'warning' : 'info'}>
                    {group.rules?.photos === false ? 'Photos Disabled' : 'Photos Enabled'}
                  </Badge>
                </div>

                <div className="form-actions" style={{ marginTop: '0.9rem' }}>
                  <Link
                    to={buildGroupRouteWithQuery('/dashboard', group.id)}
                    className="btn btn-compact btn-primary"
                    onClick={() => openGroup(group.id)}
                  >
                    Open Workspace
                  </Link>
                  <Link
                    to={buildGroupRouteWithQuery('/expenses', group.id)}
                    className="btn btn-compact"
                    onClick={() => openGroup(group.id)}
                  >
                    Expenses
                  </Link>
                  <Link
                    to={buildGroupRouteWithQuery('/media', group.id)}
                    className="btn btn-compact"
                    onClick={() => openGroup(group.id)}
                  >
                    Media
                  </Link>
                </div>
              </Card>
            );
          })}
        </div>
      ) : null}

      {activeGroupError ? (
        <div className="alert alert-danger" role="alert">
          <strong>Group Access Notice:</strong> {activeGroupError}
        </div>
      ) : null}

      {activeGroupDetails ? (
        <Card title={`Selected Group Roster — ${activeGroupDetails.name}`}>
          <ul className="wa-ledger-list" aria-label="Selected group member list">
            {activeGroupDetails.members.map((member) => {
              const role =
                member.role ?? (member.uid === activeGroupDetails.owner ? 'OWNER' : 'MEMBER');
              return (
                <li key={member.uid} className="wa-ledger-row">
                  <div className="wa-ledger-main">
                    <Avatar label={member.name || member.uid} size="sm" kind="user" />
                    <div className="wa-ledger-copy">
                      <span className="cell-primary">{member.name}</span>
                      <p className="wa-ledger-subline">{member.uid}</p>
                    </div>
                  </div>
                  <Badge tone={role === 'OWNER' ? 'success' : 'info'}>{role}</Badge>
                </li>
              );
            })}
          </ul>
        </Card>
      ) : null}
    </div>
  );
}
