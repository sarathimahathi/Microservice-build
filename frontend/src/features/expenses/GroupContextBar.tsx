import { useEffect, useState, type FormEvent } from 'react';
import { Badge } from '@/components/ui/Badge';
import { validateGroupId } from '@/features/expenses/expenseValidation';
import { formatGroupDisplayName } from '@/features/groups/groupWorkspaceState';
import { useGroupWorkspace } from '@/features/groups/GroupWorkspaceContext';

interface GroupContextBarProps {
  activeGroupId: string;
  isLoading?: boolean;
  serviceLabel?: string;
  inputId?: string;
  validateGroupIdFn?: (groupId: string) => string | null;
  onSelectGroup: (groupId: string) => void;
  onRefresh?: () => void;
}

/**
 * Compact group-scope selector synchronized with the active workspace session
 * without inventing default group identifiers.
 */
export function GroupContextBar({
  activeGroupId,
  isLoading = false,
  serviceLabel = 'Expense Service',
  inputId = 'group-context-id',
  validateGroupIdFn = validateGroupId,
  onSelectGroup,
  onRefresh,
}: GroupContextBarProps) {
  const { openedGroups, openGroup } = useGroupWorkspace();
  const [draftGroupId, setDraftGroupId] = useState(activeGroupId);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setDraftGroupId(activeGroupId);
    setError(null);
  }, [activeGroupId]);

  const handleSelect = (rawGroupId: string) => {
    const validationError = validateGroupIdFn(rawGroupId);
    if (validationError) {
      setError(validationError);
      return;
    }
    const normalized = rawGroupId.trim();
    setError(null);
    openGroup(normalized);
    onSelectGroup(normalized);
  };

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    handleSelect(draftGroupId);
  };

  return (
    <section className="wa-scope-bar" aria-label="Group workspace scope">
      <form className="wa-scope-form" onSubmit={handleSubmit} noValidate>
        <div className="field-group wa-scope-input-wrap">
          <label htmlFor={inputId}>
            Group Scope <span aria-hidden="true">*</span>
          </label>
          <input
            id={inputId}
            name="groupId"
            type="text"
            value={draftGroupId}
            maxLength={100}
            autoCorrect="off"
            autoCapitalize="none"
            spellCheck={false}
            placeholder="Enter an existing group ID..."
            aria-invalid={error ? 'true' : undefined}
            aria-describedby={error ? `${inputId}-error` : `${inputId}-help`}
            onChange={(event) => {
              setDraftGroupId(event.target.value);
              if (error) {
                setError(null);
              }
            }}
            required
          />
          {error ? (
            <span id={`${inputId}-error`} className="field-error" role="alert">
              {error}
            </span>
          ) : (
            <span id={`${inputId}-help`} className="field-help">
              Active scope for {serviceLabel}. Never fabricated by default.
            </span>
          )}
        </div>

        <div className="wa-scope-actions">
          <button type="submit" className="btn btn-compact btn-primary" disabled={isLoading}>
            {isLoading ? 'Loading...' : 'Load Group'}
          </button>
          {activeGroupId && onRefresh ? (
            <button
              type="button"
              className="btn btn-compact"
              onClick={onRefresh}
              disabled={isLoading}
            >
              Refresh
            </button>
          ) : null}
          <Badge tone={activeGroupId ? 'info' : 'warning'}>
            {activeGroupId ? formatGroupDisplayName(activeGroupId) : 'No Group Selected'}
          </Badge>
        </div>
      </form>

      {openedGroups.length > 0 ? (
        <div className="wa-scope-chips" aria-label="Recently opened workspace groups">
          <span className="wa-scope-chips-label">Opened groups:</span>
          {openedGroups.map((entry) => (
            <button
              key={entry.groupId}
              type="button"
              className={`wa-filter-chip ${entry.groupId === activeGroupId ? 'wa-filter-chip-active' : ''}`}
              onClick={() => handleSelect(entry.groupId)}
            >
              {formatGroupDisplayName(entry.groupId)}
            </button>
          ))}
        </div>
      ) : null}
    </section>
  );
}
