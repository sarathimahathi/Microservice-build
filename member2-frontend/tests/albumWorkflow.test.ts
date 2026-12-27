import assert from 'node:assert/strict';
import test from 'node:test';
import {
  associateReadyAssetsWithAlbum,
  fetchAlbumCoverMediaCandidates,
  filterAlbumsForGroup,
  isMediaEligibleForAlbumAssociation,
  validateAlbumDestinationForGroup,
} from '../src/features/media/albumUploadCoordinator';
import { validateCreateAlbumDraft } from '../src/features/media/mediaValidation';
import { createMediaApi } from '../src/services/api/mediaApi';
import { ApiClientError } from '../src/types/api';
import type {
  AlbumDetailResponse,
  AlbumResponse,
  MediaDetailResponse,
} from '../src/types/media';

const GROUP_A = '11111111-1111-4111-8111-111111111111';
const GROUP_B = '22222222-2222-4222-8222-222222222222';
const ALBUM_A = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const ALBUM_B = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

function createAlbum(overrides: Partial<AlbumResponse> = {}): AlbumResponse {
  return {
    albumId: ALBUM_A,
    groupId: GROUP_A,
    name: 'Goa Trip',
    description: 'Shared beach receipts & photos',
    createdBy: 'dev-user-alice',
    mediaCount: 2,
    createdAt: '2026-12-26T10:00:00Z',
    updatedAt: '2026-12-26T10:00:00Z',
    ...overrides,
  };
}

function createMediaDetail(
  mediaAssetId: string,
  overrides: Partial<MediaDetailResponse> = {},
): MediaDetailResponse {
  return {
    mediaAssetId,
    groupId: GROUP_A,
    uploadedBy: 'dev-user-alice',
    originalFilename: `${mediaAssetId}.png`,
    contentType: 'image/png',
    sizeBytes: 1024,
    width: 32,
    height: 32,
    caption: null,
    checksumSha256: 'hash',
    status: 'READY',
    scanStatus: 'CLEAN',
    createdAt: '2026-12-26T10:00:00Z',
    updatedAt: '2026-12-26T10:00:02Z',
    availableThumbnailVariants: ['SMALL', 'MEDIUM'],
    ...overrides,
  };
}

test('createAlbum, listGroupAlbums, removeMediaFromAlbum, and deleteAlbum target exact endpoints without deleting underlying media', async () => {
  const calls: Array<{ method: string; path: string; body?: unknown }> = [];
  const api = createMediaApi(async (path, options) => {
    calls.push({ method: options?.method ?? 'GET', path, body: options?.body });
    return undefined as never;
  });

  const valid = validateCreateAlbumDraft(GROUP_A, '  Weekend Memories ', '  Fun trip ');
  assert.deepEqual(valid.value, { name: 'Weekend Memories', description: 'Fun trip' });

  await api.createAlbum(GROUP_A, valid.value!);
  await api.listGroupAlbums(GROUP_A, { page: 0, size: 10 });
  await api.getAlbumDetails(ALBUM_A, { page: 0, size: 12 });
  await api.removeMediaFromAlbum(ALBUM_A, 'media-1');
  await api.deleteAlbum(ALBUM_A);

  assert.deepEqual(
    calls.map((c) => `${c.method} ${c.path}`),
    [
      `POST /api/v1/groups/${GROUP_A}/albums`,
      `GET /api/v1/groups/${GROUP_A}/albums?page=0&size=10`,
      `GET /api/v1/albums/${ALBUM_A}?page=0&size=12`,
      `DELETE /api/v1/albums/${ALBUM_A}/items/media-1`,
      `DELETE /api/v1/albums/${ALBUM_A}`,
    ],
  );
  // Ensure DELETE /media/{id} was never invoked during album removal or album deletion.
  assert.equal(
    calls.some((c) => c.method === 'DELETE' && c.path.startsWith('/api/v1/media/')),
    false,
  );
});

test('group isolation & switching groups never retains another group album as upload destination', () => {
  const mixedAlbums: AlbumResponse[] = [
    createAlbum({ albumId: ALBUM_A, groupId: GROUP_A, name: 'Group A Trip' }),
    createAlbum({ albumId: ALBUM_B, groupId: GROUP_B, name: 'Group B Dinner' }),
  ];

  const onlyA = filterAlbumsForGroup(mixedAlbums, GROUP_A);
  assert.equal(onlyA.length, 1);
  assert.equal(onlyA[0]?.albumId, ALBUM_A);

  // Valid same-group album resolves cleanly
  assert.equal(validateAlbumDestinationForGroup(ALBUM_A, mixedAlbums, GROUP_A)?.albumId, ALBUM_A);

  // Switching to Group B rejects Group A album ID cleanly (defaults back to General Group Photos = null)
  assert.equal(validateAlbumDestinationForGroup(ALBUM_A, mixedAlbums, GROUP_B), null);
  assert.equal(validateAlbumDestinationForGroup('', mixedAlbums, GROUP_A), null);
});

test('multi-photo album association associates only READY + CLEAN items, prevents duplicates, and handles partial failures', async () => {
  const associated = new Set<string>(['already-in-album']);
  const addedIds: string[] = [];

  const result = await associateReadyAssetsWithAlbum({
    albumId: ALBUM_A,
    groupId: GROUP_A,
    readyAssetIds: [
      'already-in-album',
      'clean-1',
      'still-processing',
      'infected-photo',
      'wrong-group-photo',
      'clean-2-fails-server',
    ],
    associatedSet: associated,
    verifyEligibility: true,
    getMediaDetails: async (id) => {
      if (id === 'still-processing') {
        return createMediaDetail(id, { status: 'PROCESSING', scanStatus: 'SCANNING' });
      }
      if (id === 'infected-photo') {
        return createMediaDetail(id, { status: 'REJECTED', scanStatus: 'INFECTED' });
      }
      if (id === 'wrong-group-photo') {
        return createMediaDetail(id, { groupId: GROUP_B });
      }
      return createMediaDetail(id);
    },
    addMediaToAlbum: async (_albumId, payload) => {
      if (payload.mediaAssetId === 'clean-2-fails-server') {
        throw new ApiClientError('Server error while adding item', 500);
      }
      addedIds.push(payload.mediaAssetId);
      return {
        mediaAssetId: payload.mediaAssetId,
        uploadedBy: 'dev-user-alice',
        originalFilename: `${payload.mediaAssetId}.png`,
        contentType: 'image/png',
        sizeBytes: 1024,
        width: 32,
        height: 32,
        caption: null,
        sortOrder: 0,
        addedBy: 'dev-user-alice',
        addedAt: '2026-12-26T10:01:00Z',
        mediaCreatedAt: '2026-12-26T10:00:00Z',
        availableThumbnailVariants: ['SMALL'],
      };
    },
  });

  assert.deepEqual(addedIds, ['clean-1']);
  assert.deepEqual(result.addedAssetIds, ['clean-1']);
  assert.deepEqual(result.skippedAssetIds, ['already-in-album']);
  assert.equal(result.failed.length, 4);
  assert.equal(
    isMediaEligibleForAlbumAssociation(createMediaDetail('x'), GROUP_A),
    true,
  );
  assert.equal(
    isMediaEligibleForAlbumAssociation(
      createMediaDetail('y', { status: 'UPLOADED', scanStatus: 'PENDING' }),
      GROUP_A,
    ),
    false,
  );
});

test('fetchAlbumCoverMediaCandidates resolves first photo covers for non-empty albums and skips empty albums', async () => {
  const queriedAlbums: string[] = [];
  const covers = await fetchAlbumCoverMediaCandidates(
    [
      createAlbum({ albumId: ALBUM_A, mediaCount: 3 }),
      createAlbum({ albumId: ALBUM_B, mediaCount: 0 }),
    ],
    undefined,
    async (albumId): Promise<AlbumDetailResponse> => {
      queriedAlbums.push(albumId);
      return {
        albumId,
        groupId: GROUP_A,
        name: 'Goa Trip',
        description: null,
        createdBy: 'dev-user-alice',
        page: 0,
        size: 1,
        totalElements: 3,
        totalPages: 3,
        hasNext: true,
        items: [
          {
            mediaAssetId: 'cover-asset-1',
            uploadedBy: 'dev-user-alice',
            originalFilename: 'sunset.png',
            contentType: 'image/png',
            sizeBytes: 2048,
            width: 32,
            height: 32,
            caption: null,
            sortOrder: 0,
            addedBy: 'dev-user-alice',
            addedAt: '2026-12-26T10:00:00Z',
            mediaCreatedAt: '2026-12-26T10:00:00Z',
            availableThumbnailVariants: ['SMALL', 'MEDIUM'],
          },
        ],
        createdAt: '2026-12-26T10:00:00Z',
        updatedAt: '2026-12-26T10:00:00Z',
      };
    },
  );

  assert.deepEqual(queriedAlbums, [ALBUM_A]);
  assert.equal(covers[ALBUM_A]?.mediaAssetId, 'cover-asset-1');
  assert.equal(covers[ALBUM_B], undefined);
});
