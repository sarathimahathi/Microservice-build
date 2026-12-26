import { ApiClientError } from '../../types/api';
import type { BadgeTone } from '../../components/ui/Badge';
import type {
  CreateAlbumRequest,
  CreateUploadIntentRequest,
  MediaStatus,
  ScanStatus,
  ThumbnailVariant,
} from '../../types/media';

export const MAX_MEDIA_GROUP_ID_LENGTH = 100;
export const SAFE_MEDIA_GROUP_ID_PATTERN = /^[a-zA-Z0-9_-]+$/;
export const MAX_MEDIA_FILENAME_LENGTH = 255;
export const MAX_MEDIA_FILE_SIZE_BYTES = 10 * 1024 * 1024;
export const MAX_MEDIA_CAPTION_LENGTH = 500;
export const MAX_ALBUM_NAME_LENGTH = 120;
export const MAX_ALBUM_DESCRIPTION_LENGTH = 500;
export const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const ALLOWED_MEDIA_MIME_TYPES = ['image/jpeg', 'image/png', 'image/gif'] as const;
export type AllowedMediaMimeType = (typeof ALLOWED_MEDIA_MIME_TYPES)[number];

const EXTENSION_TO_MIME: Record<string, AllowedMediaMimeType> = {
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  png: 'image/png',
  gif: 'image/gif',
};

const MIME_TO_EXTENSIONS: Record<AllowedMediaMimeType, readonly string[]> = {
  'image/jpeg': ['jpg', 'jpeg'],
  'image/png': ['png'],
  'image/gif': ['gif'],
};

export interface SelectedMediaFileMetadata {
  name: string;
  size: number;
  type: string;
}

export interface MediaValidationResult<T> {
  value?: T;
  errors: Record<string, string>;
}

export function validateMediaGroupId(rawGroupId: string): string | null {
  const trimmed = rawGroupId.trim();
  if (!trimmed) {
    return 'Group ID is required.';
  }
  if (trimmed.length > MAX_MEDIA_GROUP_ID_LENGTH) {
    return `Group ID must not exceed ${MAX_MEDIA_GROUP_ID_LENGTH} characters.`;
  }
  if (!SAFE_MEDIA_GROUP_ID_PATTERN.test(trimmed)) {
    return 'Group ID may contain only letters, digits, hyphens (-), and underscores (_).';
  }
  return null;
}

export function validateUuidInput(rawId: string, label = 'Media ID'): string | null {
  const trimmed = rawId.trim();
  if (!trimmed) {
    return `${label} is required.`;
  }
  if (!UUID_PATTERN.test(trimmed)) {
    return `${label} must be a valid UUID (e.g. 11111111-1111-4111-8111-000000000001).`;
  }
  return null;
}

export function validateMediaFilename(rawFilename: string): string | null {
  const trimmed = rawFilename.trim();
  if (!trimmed) {
    return 'Filename must not be blank.';
  }
  if (trimmed.length > MAX_MEDIA_FILENAME_LENGTH) {
    return `Filename must not exceed ${MAX_MEDIA_FILENAME_LENGTH} characters.`;
  }
  for (let index = 0; index < trimmed.length; index += 1) {
    const code = trimmed.charCodeAt(index);
    if (code < 0x20 || code === 0x7f) {
      return 'Filename contains unsupported control characters.';
    }
  }
  if (trimmed.includes('/') || trimmed.includes('\\') || trimmed.includes('..')) {
    return 'Filename must not contain path separators or traversal sequences.';
  }
  const lastDot = trimmed.lastIndexOf('.');
  if (lastDot <= 0 || lastDot === trimmed.length - 1) {
    return 'Filename must include a valid image extension (.jpg, .jpeg, .png, .gif).';
  }
  const extension = trimmed.slice(lastDot + 1).toLowerCase();
  if (!EXTENSION_TO_MIME[extension]) {
    return `Unsupported extension '.${extension}'. Allowed extensions: jpg, jpeg, png, gif.`;
  }
  return null;
}

export function validateCaptionInput(rawCaption: string): {
  value: string | null;
  error: string | null;
} {
  const trimmed = rawCaption.trim();
  if (!trimmed) {
    return { value: null, error: null };
  }
  if (trimmed.length > MAX_MEDIA_CAPTION_LENGTH) {
    return {
      value: null,
      error: `Caption must not exceed ${MAX_MEDIA_CAPTION_LENGTH} characters.`,
    };
  }
  return { value: trimmed, error: null };
}

export function validateUploadSelection(
  groupId: string,
  file: SelectedMediaFileMetadata | null,
  rawCaption: string,
): MediaValidationResult<CreateUploadIntentRequest> {
  const errors: Record<string, string> = {};

  const groupError = validateMediaGroupId(groupId);
  if (groupError) {
    errors.groupId = groupError;
  }

  if (!file) {
    errors.file = 'Select a JPEG, PNG, or GIF image file to upload.';
  } else {
    const filenameError = validateMediaFilename(file.name);
    if (filenameError) {
      errors.file = filenameError;
    } else if (!Number.isFinite(file.size) || file.size <= 0) {
      errors.file = 'Selected image file must not be empty.';
    } else if (file.size > MAX_MEDIA_FILE_SIZE_BYTES) {
      errors.file = `Image size (${formatBytes(file.size)}) exceeds the 10 MB maximum limit.`;
    } else {
      const normalizedMime = file.type.split(';', 2)[0]?.trim().toLowerCase() ?? '';
      const lastDot = file.name.trim().lastIndexOf('.');
      const extension = file.name.trim().slice(lastDot + 1).toLowerCase();
      const expectedMimeForExt = EXTENSION_TO_MIME[extension];

      if (!normalizedMime) {
        errors.file = 'File MIME type could not be verified. Allowed: image/jpeg, image/png, image/gif.';
      } else if (!(ALLOWED_MEDIA_MIME_TYPES as readonly string[]).includes(normalizedMime)) {
        errors.file = `Unsupported content type '${normalizedMime}'. Allowed: image/jpeg, image/png, image/gif.`;
      } else if (
        expectedMimeForExt &&
        normalizedMime !== expectedMimeForExt &&
        !MIME_TO_EXTENSIONS[normalizedMime as AllowedMediaMimeType]?.includes(extension)
      ) {
        errors.file = `File extension '.${extension}' does not match content type '${normalizedMime}'.`;
      }
    }
  }

  const captionCheck = validateCaptionInput(rawCaption);
  if (captionCheck.error) {
    errors.caption = captionCheck.error;
  }

  if (Object.keys(errors).length > 0 || !file) {
    return { errors };
  }

  return {
    errors: {},
    value: {
      originalFilename: file.name.trim(),
      contentType: file.type.split(';', 2)[0]!.trim().toLowerCase(),
      expectedSizeBytes: file.size,
      caption: captionCheck.value,
    },
  };
}

export function validateCreateAlbumDraft(
  groupId: string,
  rawName: string,
  rawDescription: string,
): MediaValidationResult<CreateAlbumRequest> {
  const errors: Record<string, string> = {};

  const groupError = validateMediaGroupId(groupId);
  if (groupError) {
    errors.groupId = groupError;
  }

  const name = rawName.trim();
  if (!name) {
    errors.name = 'Album name is required.';
  } else if (name.length > MAX_ALBUM_NAME_LENGTH) {
    errors.name = `Album name must not exceed ${MAX_ALBUM_NAME_LENGTH} characters.`;
  }

  const descriptionTrimmed = rawDescription.trim();
  if (descriptionTrimmed.length > MAX_ALBUM_DESCRIPTION_LENGTH) {
    errors.description = `Album description must not exceed ${MAX_ALBUM_DESCRIPTION_LENGTH} characters.`;
  }

  if (Object.keys(errors).length > 0) {
    return { errors };
  }

  return {
    errors: {},
    value: {
      name,
      description: descriptionTrimmed ? descriptionTrimmed : null,
    },
  };
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) {
    return '0 B';
  }
  if (bytes < 1024) {
    return `${Math.round(bytes)} B`;
  }
  const units = ['KB', 'MB', 'GB', 'TB'];
  let value = bytes / 1024;
  let unitIndex = 0;
  while (value >= 1024 && unitIndex < units.length - 1) {
    value /= 1024;
    unitIndex += 1;
  }
  return `${value.toFixed(value >= 100 ? 0 : 1)} ${units[unitIndex]}`;
}

export function getMediaStatusBadgeTone(status: MediaStatus): BadgeTone {
  switch (status) {
    case 'READY':
      return 'success';
    case 'PENDING_UPLOAD':
    case 'UPLOADED':
    case 'PROCESSING':
      return 'info';
    case 'FAILED_RETRYABLE':
    case 'EXPIRED':
      return 'warning';
    case 'REJECTED':
    case 'DELETED':
    case 'MODERATED_REMOVED':
      return 'danger';
    default:
      return 'info';
  }
}

export function getScanStatusBadgeTone(status: ScanStatus): BadgeTone {
  switch (status) {
    case 'CLEAN':
      return 'success';
    case 'PENDING':
    case 'SCANNING':
      return 'info';
    case 'FAILED':
      return 'warning';
    case 'INFECTED':
      return 'danger';
    default:
      return 'info';
  }
}

export function canEditOrDeleteMedia(status: MediaStatus, scanStatus: ScanStatus): boolean {
  return status === 'READY' && scanStatus === 'CLEAN';
}

export function pickPreferredThumbnailUrl<
  T extends { variant: ThumbnailVariant; url: string },
>(thumbnails: readonly T[]): string | null {
  const priority: readonly ThumbnailVariant[] = ['MEDIUM', 'SMALL', 'LARGE'];
  for (const preferred of priority) {
    const match = thumbnails.find((item) => item.variant === preferred && isSafeHttpUrl(item.url));
    if (match) {
      return match.url;
    }
  }
  const fallback = thumbnails.find((item) => isSafeHttpUrl(item.url));
  return fallback ? fallback.url : null;
}

export function isSafeHttpUrl(rawUrl: string | null | undefined): boolean {
  if (!rawUrl || !rawUrl.trim()) {
    return false;
  }
  try {
    const parsed = new URL(rawUrl);
    return parsed.protocol === 'http:' || parsed.protocol === 'https:';
  } catch {
    return false;
  }
}

export function describeMediaApiError(error: unknown): {
  title: string;
  message: string;
  isBoundaryUnavailable: boolean;
  fieldErrors?: Record<string, string>;
} {
  if (error instanceof ApiClientError) {
    if (error.status === 401) {
      return {
        title: 'Authentication Required (HTTP 401)',
        message:
          'This request reached Media Service via APISIX without a verified user session. Login will be available once Identity Service authentication is wired.',
        isBoundaryUnavailable: true,
      };
    }
    if (error.status === 403) {
      return {
        title: 'Access Denied (HTTP 403)',
        message: error.message || 'You are not authorized for this group, album, or media asset.',
        isBoundaryUnavailable: false,
      };
    }
    if (error.status === 404) {
      return {
        title: 'Resource Not Found (HTTP 404)',
        message:
          error.message ||
          'The requested media asset or album was not found or is no longer eligible for access.',
        isBoundaryUnavailable: false,
      };
    }
    if (error.status === 410) {
      return {
        title: 'Upload Session Expired (HTTP 410)',
        message:
          error.message ||
          'The presigned upload session expired before completion. Request a fresh upload intent and try again.',
        isBoundaryUnavailable: false,
      };
    }
    if (error.status === 413) {
      return {
        title: 'Storage Quota or Size Limit Exceeded (HTTP 413)',
        message:
          error.message ||
          'The group storage quota or maximum file size limit prevents this upload.',
        isBoundaryUnavailable: false,
      };
    }
    if (error.status === 503) {
      return {
        title: 'Service Boundary Unavailable (HTTP 503)',
        message:
          error.message ||
          'Group authorization or downstream storage/scanning is unavailable. Requests fail closed until dependencies are healthy.',
        isBoundaryUnavailable: true,
      };
    }
    if (error.kind === 'timeout' || error.kind === 'network') {
      return {
        title: error.kind === 'timeout' ? 'Gateway Request Timed Out' : 'Gateway Network Error',
        message: error.message,
        isBoundaryUnavailable: false,
      };
    }
    return {
      title: error.status > 0 ? `Request Failed (HTTP ${error.status})` : 'Request Failed',
      message: error.message,
      isBoundaryUnavailable: false,
      fieldErrors: error.fieldErrors,
    };
  }

  return {
    title: 'Unexpected Error',
    message: error instanceof Error ? error.message : 'An unexpected error occurred.',
    isBoundaryUnavailable: false,
  };
}
