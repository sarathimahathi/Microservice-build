import { apiRequest, buildQueryString } from './client';
import type { ApiCallContext, PaginationParams } from '../../types/api';
import type {
  AddAlbumItemRequest,
  AlbumDetailResponse,
  AlbumItemResponse,
  AlbumListResponse,
  AlbumResponse,
  CompleteUploadRequest,
  CompleteUploadResponse,
  CreateAlbumRequest,
  CreateUploadIntentRequest,
  MediaDetailResponse,
  MediaDownloadResponse,
  MediaGalleryResponse,
  MediaThumbnailsResponse,
  StorageUsageResponse,
  UpdateMediaMetadataRequest,
  UploadIntentResponse,
} from '../../types/media';

export type MediaApiRequester = typeof apiRequest;

export function createMediaApi(request: MediaApiRequester = apiRequest) {
  return {
    initiateUpload(
      groupId: string,
      payload: CreateUploadIntentRequest,
      context?: ApiCallContext,
    ): Promise<UploadIntentResponse> {
      return request<UploadIntentResponse>(
        `/api/v1/groups/${encodeURIComponent(groupId)}/media/uploads`,
        {
          method: 'POST',
          body: payload,
          ...context,
        },
      );
    },

    completeUpload(
      mediaId: string,
      payload?: CompleteUploadRequest,
      context?: ApiCallContext,
    ): Promise<CompleteUploadResponse> {
      return request<CompleteUploadResponse>(`/api/v1/media/${encodeURIComponent(mediaId)}/complete`, {
        method: 'POST',
        body: payload ?? {},
        ...context,
      });
    },

    listGroupMedia(
      groupId: string,
      query?: PaginationParams,
      context?: ApiCallContext,
    ): Promise<MediaGalleryResponse> {
      const qs = buildQueryString(query);
      return request<MediaGalleryResponse>(
        `/api/v1/groups/${encodeURIComponent(groupId)}/media${qs}`,
        {
          method: 'GET',
          ...context,
        },
      );
    },

    getMediaDetails(mediaId: string, context?: ApiCallContext): Promise<MediaDetailResponse> {
      return request<MediaDetailResponse>(`/api/v1/media/${encodeURIComponent(mediaId)}`, {
        method: 'GET',
        ...context,
      });
    },

    getMediaThumbnails(mediaId: string, context?: ApiCallContext): Promise<MediaThumbnailsResponse> {
      return request<MediaThumbnailsResponse>(
        `/api/v1/media/${encodeURIComponent(mediaId)}/thumbnails`,
        {
          method: 'GET',
          ...context,
        },
      );
    },

    getMediaDownloadUrl(mediaId: string, context?: ApiCallContext): Promise<MediaDownloadResponse> {
      return request<MediaDownloadResponse>(`/api/v1/media/${encodeURIComponent(mediaId)}/download`, {
        method: 'GET',
        ...context,
      });
    },

    updateMediaMetadata(
      mediaId: string,
      payload: UpdateMediaMetadataRequest,
      context?: ApiCallContext,
    ): Promise<MediaDetailResponse> {
      return request<MediaDetailResponse>(`/api/v1/media/${encodeURIComponent(mediaId)}`, {
        method: 'PATCH',
        body: payload,
        ...context,
      });
    },

    deleteMedia(mediaId: string, context?: ApiCallContext): Promise<void> {
      return request<void>(`/api/v1/media/${encodeURIComponent(mediaId)}`, {
        method: 'DELETE',
        ...context,
      });
    },

    createAlbum(
      groupId: string,
      payload: CreateAlbumRequest,
      context?: ApiCallContext,
    ): Promise<AlbumResponse> {
      return request<AlbumResponse>(`/api/v1/groups/${encodeURIComponent(groupId)}/albums`, {
        method: 'POST',
        body: payload,
        ...context,
      });
    },

    listGroupAlbums(
      groupId: string,
      query?: PaginationParams,
      context?: ApiCallContext,
    ): Promise<AlbumListResponse> {
      const qs = buildQueryString(query);
      return request<AlbumListResponse>(
        `/api/v1/groups/${encodeURIComponent(groupId)}/albums${qs}`,
        {
          method: 'GET',
          ...context,
        },
      );
    },

    getAlbumDetails(
      albumId: string,
      query?: PaginationParams,
      context?: ApiCallContext,
    ): Promise<AlbumDetailResponse> {
      const qs = buildQueryString(query);
      return request<AlbumDetailResponse>(`/api/v1/albums/${encodeURIComponent(albumId)}${qs}`, {
        method: 'GET',
        ...context,
      });
    },

    addMediaToAlbum(
      albumId: string,
      payload: AddAlbumItemRequest,
      context?: ApiCallContext,
    ): Promise<AlbumItemResponse> {
      return request<AlbumItemResponse>(`/api/v1/albums/${encodeURIComponent(albumId)}/items`, {
        method: 'POST',
        body: payload,
        ...context,
      });
    },

    removeMediaFromAlbum(
      albumId: string,
      mediaId: string,
      context?: ApiCallContext,
    ): Promise<void> {
      return request<void>(
        `/api/v1/albums/${encodeURIComponent(albumId)}/items/${encodeURIComponent(mediaId)}`,
        {
          method: 'DELETE',
          ...context,
        },
      );
    },

    deleteAlbum(albumId: string, context?: ApiCallContext): Promise<void> {
      return request<void>(`/api/v1/albums/${encodeURIComponent(albumId)}`, {
        method: 'DELETE',
        ...context,
      });
    },

    getGroupStorageUsage(groupId: string, context?: ApiCallContext): Promise<StorageUsageResponse> {
      return request<StorageUsageResponse>(
        `/api/v1/groups/${encodeURIComponent(groupId)}/storage-usage`,
        {
          method: 'GET',
          ...context,
        },
      );
    },
  };
}

export const mediaApi = createMediaApi();
