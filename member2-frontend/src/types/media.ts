export type MediaStatus =
  | 'PENDING_UPLOAD'
  | 'UPLOADED'
  | 'PROCESSING'
  | 'READY'
  | 'REJECTED'
  | 'FAILED_RETRYABLE'
  | 'EXPIRED'
  | 'DELETED'
  | 'MODERATED_REMOVED';

export type ScanStatus = 'PENDING' | 'SCANNING' | 'CLEAN' | 'INFECTED' | 'FAILED';

export type UploadSessionStatus =
  | 'INITIATED'
  | 'UPLOADING'
  | 'COMPLETED'
  | 'FAILED'
  | 'EXPIRED'
  | 'CANCELLED';

export type ThumbnailVariant = 'SMALL' | 'MEDIUM' | 'LARGE';

export interface CreateUploadIntentRequest {
  originalFilename: string;
  contentType: string;
  expectedSizeBytes: number;
  caption?: string | null;
}

export interface UploadIntentResponse {
  uploadSessionId: string;
  mediaAssetId: string;
  groupId: string;
  status: UploadSessionStatus;
  mediaStatus: MediaStatus;
  expectedContentType: string;
  expectedSizeBytes: number;
  uploadUrl: string;
  uploadMethod: string;
  formFields: Record<string, string>;
  expiresAt: string;
  createdAt: string;
}

export interface CompleteUploadRequest {
  uploadSessionId?: string | null;
}

export interface CompleteUploadResponse {
  mediaAssetId: string;
  uploadSessionId: string;
  groupId: string;
  mediaStatus: MediaStatus;
  scanStatus: ScanStatus;
  uploadSessionStatus: UploadSessionStatus;
  contentType: string;
  sizeBytes: number;
  checksumSha256: string;
  completedAt: string;
  updatedAt: string;
}

export interface MediaGalleryItemResponse {
  mediaAssetId: string;
  groupId: string;
  uploadedBy: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  width: number | null;
  height: number | null;
  caption: string | null;
  createdAt: string;
  availableThumbnailVariants: ThumbnailVariant[];
}

export interface MediaGalleryResponse {
  groupId: string;
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  items: MediaGalleryItemResponse[];
}

export interface MediaDetailResponse {
  mediaAssetId: string;
  groupId: string;
  uploadedBy: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  width: number | null;
  height: number | null;
  caption: string | null;
  checksumSha256: string | null;
  status: MediaStatus;
  scanStatus: ScanStatus;
  createdAt: string;
  updatedAt: string;
  availableThumbnailVariants: ThumbnailVariant[];
}

export interface MediaThumbnailItemResponse {
  variant: ThumbnailVariant;
  contentType: string;
  width: number;
  height: number;
  sizeBytes: number;
  url: string;
  expiresAt: string;
}

export interface MediaThumbnailsResponse {
  mediaAssetId: string;
  groupId: string;
  expiresInSeconds: number;
  expiresAt: string;
  thumbnails: MediaThumbnailItemResponse[];
}

export interface MediaDownloadResponse {
  mediaAssetId: string;
  groupId: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  downloadUrl: string;
  expiresInSeconds: number;
  expiresAt: string;
}

export interface UpdateMediaMetadataRequest {
  caption?: string | null;
}

export interface CreateAlbumRequest {
  name: string;
  description?: string | null;
}

export interface AlbumResponse {
  albumId: string;
  groupId: string;
  name: string;
  description: string | null;
  createdBy: string;
  mediaCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface AlbumListResponse {
  groupId: string;
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  albums: AlbumResponse[];
}

export interface AlbumItemResponse {
  mediaAssetId: string;
  uploadedBy: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  width: number | null;
  height: number | null;
  caption: string | null;
  sortOrder: number | null;
  addedBy: string;
  addedAt: string;
  mediaCreatedAt: string;
  availableThumbnailVariants: ThumbnailVariant[];
}

export interface AlbumDetailResponse {
  albumId: string;
  groupId: string;
  name: string;
  description: string | null;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  items: AlbumItemResponse[];
}

export interface AddAlbumItemRequest {
  mediaAssetId: string;
}

export interface StorageUsageResponse {
  groupId: string;
  quotaLimitBytes: number;
  usedBytes: number;
  reservedBytes: number;
  availableBytes: number;
  usedPercentage: number;
  assetCount: number;
  updatedAt: string;
}
