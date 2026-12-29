import { useEffect, useId, useRef } from 'react';
import { useGroupWorkspace } from '../groups/GroupWorkspaceContext';
import { CreateExpenseForm } from './CreateExpenseForm';
import type { ExpenseResponse } from '../../types/expense';

interface CreateExpenseDialogProps {
  open: boolean;
  groupId: string;
  defaultPayerUserId?: string;
  onClose: () => void;
  onCreated: (expense: ExpenseResponse) => void;
}

/**
 * Accessible native modal dialog housing the redesigned expense creation workflow.
 */
export function CreateExpenseDialog({
  open,
  groupId,
  defaultPayerUserId,
  onClose,
  onCreated,
}: CreateExpenseDialogProps) {
  const {activeGroupDetails} = useGroupWorkspace();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) {
      return;
    }
    if (open && !dialog.open) {
      dialog.showModal();
    } else if (!open && dialog.open) {
      dialog.close();
    }
  }, [open]);

  return (
    <dialog
      ref={dialogRef}
      className="wa-modal-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
    >
      <div className="wa-modal-header">
        <div>
          <h1 id={titleId} className="wa-modal-title">
            New Group Expense
          </h1>
          <p className="wa-modal-subtitle">{activeGroupDetails?.name || groupId}</p>
        </div>
        <button
          type="button"
          className="btn btn-compact"
          onClick={onClose}
          aria-label="Close new expense dialog"
        >
          Close
        </button>
      </div>

      <div className="wa-modal-body">
        {open ? (
          <CreateExpenseForm
            groupId={groupId}
            defaultPayerUserId={defaultPayerUserId}
            embeddedInDialog
            onCancel={onClose}
            onCreated={onCreated}
          />
        ) : null}
      </div>
    </dialog>
  );
}
