import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useToast } from '@/components/ui/ToastContext';
import {
  describeMediaApiError,
  MAX_ALBUM_DESCRIPTION_LENGTH,
  MAX_ALBUM_NAME_LENGTH,
  validateCreateAlbumDraft,
} from '@/features/media/mediaValidation';
import { mediaApi } from '@/services/api';
import type { AlbumResponse } from '@/types/media';

interface CreateAlbumDialogProps {
  open: boolean;
  groupId: string;
  onClose: () => void;
  onCreated: (album: AlbumResponse) => void;
}

/**
 * Group-scoped dialog for creating a shared album (trips, events, memories).
 */
export function CreateAlbumDialog({
  open,
  groupId,
  onClose,
  onCreated,
}: CreateAlbumDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const inFlightRef = useRef(false);
  const titleId = useId();
  const nameInputId = useId();
  const descriptionInputId = useId();
  const { pushToast } = useToast();

  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) {
      return;
    }
    if (open && !dialog.open) {
      setName('');
      setDescription('');
      setFieldErrors({});
      setSubmitError(null);
      dialog.showModal();
    } else if (!open && dialog.open) {
      dialog.close();
    }
  }, [open, groupId]);

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!groupId || inFlightRef.current) {
      return;
    }

    const validation = validateCreateAlbumDraft(groupId, name, description);
    if (!validation.value) {
      setFieldErrors(validation.errors);
      return;
    }

    setFieldErrors({});
    setSubmitError(null);
    inFlightRef.current = true;
    setIsSubmitting(true);

    try {
      const created = await mediaApi.createAlbum(groupId, validation.value);
      pushToast({
        tone: 'success',
        title: 'Album Created',
        message: `"${created.name}" is ready for shared photos.`,
      });
      onCreated(created);
    } catch (error) {
      const described = describeMediaApiError(error);
      if (described.fieldErrors) {
        setFieldErrors(described.fieldErrors);
      }
      setSubmitError(described.message);
    } finally {
      inFlightRef.current = false;
      setIsSubmitting(false);
    }
  };

  return (
    <dialog
      ref={dialogRef}
      className="wa-modal-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        if (!isSubmitting) {
          onClose();
        }
      }}
    >
      <div className="wa-modal-header">
        <div>
          <h1 id={titleId} className="wa-modal-title">
            Create Album
          </h1>
          <p className="wa-modal-subtitle">
            Group photos by trip, celebration, or shared event
          </p>
        </div>
        <button
          type="button"
          className="btn btn-compact"
          disabled={isSubmitting}
          onClick={onClose}
          aria-label="Close create album dialog"
        >
          Close
        </button>
      </div>

      <div className="wa-modal-body">
        <form className="stacked-form" onSubmit={(e) => void handleSubmit(e)} noValidate>
          <div className="field-group">
            <label htmlFor={nameInputId}>
              Album Name <span aria-hidden="true">*</span>
            </label>
            <input
              id={nameInputId}
              name="albumName"
              type="text"
              autoFocus={open}
              maxLength={MAX_ALBUM_NAME_LENGTH}
              value={name}
              disabled={isSubmitting}
              placeholder="e.g., Goa Weekend Trip"
              aria-invalid={fieldErrors.name ? 'true' : undefined}
              aria-describedby={fieldErrors.name ? `${nameInputId}-error` : undefined}
              onChange={(e) => {
                setName(e.target.value);
                if (fieldErrors.name) {
                  setFieldErrors((prev) => {
                    const next = { ...prev };
                    delete next.name;
                    return next;
                  });
                }
              }}
              required
            />
            {fieldErrors.name ? (
              <span id={`${nameInputId}-error`} className="field-error" role="alert">
                {fieldErrors.name}
              </span>
            ) : null}
          </div>

          <div className="field-group">
            <label htmlFor={descriptionInputId}>Description (optional)</label>
            <textarea
              id={descriptionInputId}
              name="albumDescription"
              rows={2}
              maxLength={MAX_ALBUM_DESCRIPTION_LENGTH}
              value={description}
              disabled={isSubmitting}
              placeholder="Optional summary (e.g., Dinner receipts & beach sunset photos)"
              aria-invalid={fieldErrors.description ? 'true' : undefined}
              aria-describedby={
                fieldErrors.description ? `${descriptionInputId}-error` : undefined
              }
              onChange={(e) => {
                setDescription(e.target.value);
                if (fieldErrors.description) {
                  setFieldErrors((prev) => {
                    const next = { ...prev };
                    delete next.description;
                    return next;
                  });
                }
              }}
            />
            {fieldErrors.description ? (
              <span id={`${descriptionInputId}-error`} className="field-error" role="alert">
                {fieldErrors.description}
              </span>
            ) : null}
          </div>

          {submitError ? (
            <div className="alert alert-danger" role="alert">
              {submitError}
            </div>
          ) : null}

          <div className="form-actions">
            <button
              type="button"
              className="btn"
              disabled={isSubmitting}
              onClick={onClose}
            >
              Cancel
            </button>
            <button type="submit" className="btn btn-primary" disabled={isSubmitting}>
              {isSubmitting ? 'Creating...' : 'Create Album'}
            </button>
          </div>
        </form>
      </div>
    </dialog>
  );
}
