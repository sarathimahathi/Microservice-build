import { useEffect, useId, useMemo, useRef, useState } from 'react';
import {
  filterAlbumsForGroup,
  type AlbumSummaryLike,
  type PendingUploadTarget,
} from '@/features/media/albumUploadCoordinator';
import { UploadMediaPanel } from '@/features/media/UploadMediaPanel';
import { mediaApi } from '@/services/api';
import { ApiClientError } from '@/types/api';
import type { AlbumResponse, CompleteUploadResponse } from '@/types/media';

interface UploadMediaDialogProps {
  open: boolean;
  groupId: string;
  groupAlbums?: readonly AlbumSummaryLike[];
  defaultAlbumId?: string;
  lockAlbumDestination?: boolean;
  onClose: () => void;
  onUploadCompleted: (result: CompleteUploadResponse) => void;
  onAssetReady?: (readyMediaAssetIds: string[]) => void;
  onAlbumAssociationComplete?: (summary: {
    albumId: string;
    addedAssetIds: string[];
    failedCount: number;
  }) => void;
  onPendingHandoff?: (pendingTargets: PendingUploadTarget[]) => void;
  onBatchFinished?: (completedCount: number) => void;
}

/**
 * Responsive native modal dialog for single or multi-photo upload via existing Media Service APIs,
 * with optional group-scoped album destination selection.
 */
export function UploadMediaDialog({
  open,
  groupId,
  groupAlbums,
  defaultAlbumId = '',
  lockAlbumDestination = false,
  onClose,
  onUploadCompleted,
  onAssetReady,
  onAlbumAssociationComplete,
  onPendingHandoff,
  onBatchFinished,
}: UploadMediaDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const [fetchedAlbums, setFetchedAlbums] = useState<AlbumResponse[]>([]);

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

  // If caller did not pass groupAlbums (e.g. Timeline composer), load current group's albums on open.
  useEffect(() => {
    if (!open || !groupId || groupAlbums !== undefined) {
      return;
    }
    const controller = new AbortController();
    void mediaApi
      .listGroupAlbums(groupId, { page: 0, size: 50 }, { signal: controller.signal })
      .then((res) => {
        if (!controller.signal.aborted) {
          setFetchedAlbums(filterAlbumsForGroup(res.albums, groupId));
        }
      })
      .catch((error) => {
        if (error instanceof ApiClientError && error.kind === 'aborted') {
          return;
        }
        setFetchedAlbums([]);
      });
    return () => controller.abort();
  }, [groupAlbums, groupId, open]);

  useEffect(() => {
    setFetchedAlbums([]);
  }, [groupId]);

  const effectiveAlbums = useMemo(
    () => filterAlbumsForGroup(groupAlbums ?? fetchedAlbums, groupId),
    [fetchedAlbums, groupAlbums, groupId],
  );

  return (
    <dialog
      ref={dialogRef}
      className="wa-modal-dialog cu-upload-modal-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
    >
      <div className="wa-modal-header">
        <div>
          <h1 id={titleId} className="wa-modal-title">
            Share Photos
          </h1>
          <p className="wa-modal-subtitle">
            Drop or choose one or more photos · Private group storage
          </p>
        </div>
        <button
          type="button"
          className="btn btn-compact"
          onClick={onClose}
          aria-label="Close upload photos dialog"
        >
          Close
        </button>
      </div>

      <div className="wa-modal-body">
        {open ? (
          <UploadMediaPanel
            groupId={groupId}
            embeddedInDialog
            groupAlbums={effectiveAlbums}
            defaultAlbumId={defaultAlbumId}
            lockAlbumDestination={lockAlbumDestination}
            onUploadCompleted={onUploadCompleted}
            onAssetReady={onAssetReady}
            onAlbumAssociationComplete={onAlbumAssociationComplete}
            onPendingHandoff={onPendingHandoff}
            onBatchFinished={onBatchFinished}
            onCancelPanel={onClose}
          />
        ) : null}
      </div>
    </dialog>
  );
}
