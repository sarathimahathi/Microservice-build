import assert from 'node:assert/strict';
import test from 'node:test';
import {
  describeDownloadFailure,
  downloadOriginalMediaFile,
  isPresignedDownloadExpired,
} from '../src/features/media/mediaDownload';
import {
  classifyMediaPollResponse,
  watchMediaProcessingBatch,
  type MediaPollUpdate,
} from '../src/features/media/mediaProcessingTracker';
import { ApiClientError } from '../src/types/api';
import type { MediaDetailResponse, MediaDownloadResponse } from '../src/types/media';

function createDetail(
  mediaAssetId: string,
  overrides: Partial<MediaDetailResponse> = {},
): MediaDetailResponse {
  return {
    mediaAssetId,
    groupId: '11111111-1111-4111-8111-000000000001',
    uploadedBy: 'dev-user-alice',
    originalFilename: 'photo.png',
    contentType: 'image/png',
    sizeBytes: 2048,
    width: 120,
    height: 120,
    caption: 'Receipt',
    checksumSha256: 'abc123',
    status: 'READY',
    scanStatus: 'CLEAN',
    createdAt: '2026-12-26T10:00:00Z',
    updatedAt: '2026-12-26T10:00:05Z',
    availableThumbnailVariants: ['SMALL', 'MEDIUM'],
    ...overrides,
  };
}

function createDownloadMeta(
  overrides: Partial<MediaDownloadResponse> = {},
): MediaDownloadResponse {
  return {
    mediaAssetId: '11111111-1111-4111-8111-000000000001',
    groupId: '11111111-1111-4111-8111-000000000001',
    originalFilename: 'harbor-dinner-original.png',
    contentType: 'image/png',
    sizeBytes: 4096,
    downloadUrl: 'http://localhost:9000/circleup-media/groups/g1/harbor.png?sig=fresh',
    expiresInSeconds: 300,
    expiresAt: new Date(Date.now() + 120_000).toISOString(),
    ...overrides,
  };
}

// Provide minimal global window.setTimeout / clearTimeout shim when running under plain Node.
if (typeof globalThis.window === 'undefined') {
  (globalThis as unknown as { window: typeof globalThis }).window = globalThis;
}

test('1 & 2 & 3. Gallery refresh triggers only on READY + CLEAN after temporary 404 and PROCESSING responses', async () => {
  const controller = new AbortController();
  let callCount = 0;
  const readyBatches: string[][] = [];
  const updates: MediaPollUpdate[] = [];

  await watchMediaProcessingBatch({
    mediaAssetIds: ['asset-1'],
    signal: controller.signal,
    initialDelayMs: 0,
    intervalMs: 0,
    maxAttempts: 6,
    getMediaDetails: async (id) => {
      callCount += 1;
      if (callCount === 1) {
        // Temporary 404 returned while asset is still being processed by worker.
        throw new ApiClientError('Media not ready yet', 404);
      }
      if (callCount === 2) {
        // Non-terminal PROCESSING / SCANNING state: must not trigger premature gallery refresh.
        return createDetail(id, { status: 'PROCESSING', scanStatus: 'SCANNING' });
      }
      return createDetail(id, { status: 'READY', scanStatus: 'CLEAN' });
    },
    onItemUpdate: (u) => updates.push(u),
    onReadyAssets: (ids) => readyBatches.push(ids),
  });

  assert.equal(callCount, 3);
  assert.deepEqual(readyBatches, [['asset-1']]);
  assert.deepEqual(
    updates.map((u) => u.outcome),
    ['processing', 'processing', 'ready'],
  );
});

test('4a. Terminal processing failure (REJECTED / INFECTED / HTTP 403) stops polling and never triggers gallery refresh', async () => {
  const controller = new AbortController();
  let calls = 0;
  const readyBatches: string[][] = [];
  const updates: MediaPollUpdate[] = [];

  await watchMediaProcessingBatch({
    mediaAssetIds: ['asset-bad', 'asset-unauth'],
    signal: controller.signal,
    initialDelayMs: 0,
    intervalMs: 0,
    maxAttempts: 5,
    getMediaDetails: async (id) => {
      calls += 1;
      if (id === 'asset-bad') {
        return createDetail(id, {
          originalFilename: 'malware.png',
          status: 'REJECTED',
          scanStatus: 'INFECTED',
        });
      }
      throw new ApiClientError('Forbidden', 403);
    },
    onItemUpdate: (u) => updates.push(u),
    onReadyAssets: (ids) => readyBatches.push(ids),
  });

  // Both settled on attempt #1 and stopped immediately without retrying up to maxAttempts=5.
  assert.equal(calls, 2);
  assert.equal(readyBatches.length, 0);
  const badUpdate = updates.find((u) => u.mediaAssetId === 'asset-bad');
  const unauthUpdate = updates.find((u) => u.mediaAssetId === 'asset-unauth');
  assert.equal(badUpdate?.outcome, 'rejected');
  assert.equal(badUpdate?.errorTitle, 'Malware Scan Rejected File');
  assert.equal(unauthUpdate?.outcome, 'error');
});

test('4b. Processing polling stops cleanly after maxAttempts timeout without false success', async () => {
  const controller = new AbortController();
  let calls = 0;
  const readyBatches: string[][] = [];
  let timedOutIds: string[] = [];

  await watchMediaProcessingBatch({
    mediaAssetIds: ['asset-slow'],
    signal: controller.signal,
    initialDelayMs: 0,
    intervalMs: 0,
    maxAttempts: 3,
    getMediaDetails: async () => {
      calls += 1;
      throw new ApiClientError('Still processing', 404);
    },
    onReadyAssets: (ids) => readyBatches.push(ids),
    onTimeout: (ids) => {
      timedOutIds = ids;
    },
  });

  assert.equal(calls, 3);
  assert.equal(readyBatches.length, 0);
  assert.deepEqual(timedOutIds, ['asset-slow']);
});

test('5. Original image download fetches presigned bytes, preserves originalFilename, and revokes temporary object URL', async () => {
  const savedTriggers: Array<{ blobUrl: string; filename: string }> = [];
  const revokedUrls: string[] = [];
  const fetchedUrls: Array<{ url: string; credentials?: RequestCredentials }> = [];

  const result = await downloadOriginalMediaFile({
    mediaId: '11111111-1111-4111-8111-000000000001',
    fallbackFilename: 'fallback.png',
    getDownloadUrl: async () => createDownloadMeta({ originalFilename: 'original-receipt-hi.png' }),
    fetchImpl: async (input, init) => {
      fetchedUrls.push({ url: String(input), credentials: init?.credentials });
      return new Response(new Uint8Array([137, 80, 78, 71, 1, 2, 3]), {
        status: 200,
        headers: { 'Content-Type': 'image/png' },
      });
    },
    createObjectUrl: () => 'blob:http://localhost:5173/temp-download-1',
    revokeObjectUrl: (url) => revokedUrls.push(url),
    triggerBrowserSave: (blobUrl, filename) => savedTriggers.push({ blobUrl, filename }),
  });

  // Assert no cookies/credentials forwarded to presigned storage fetch and original filename preserved.
  assert.equal(fetchedUrls.length, 1);
  assert.equal(fetchedUrls[0]?.credentials, 'omit');
  assert.equal(result.filename, 'original-receipt-hi.png');
  assert.equal(result.refreshedExpiredUrl, false);
  assert.deepEqual(savedTriggers, [
    {
      blobUrl: 'blob:http://localhost:5173/temp-download-1',
      filename: 'original-receipt-hi.png',
    },
  ]);

  // Wait briefly for deferred revokeObjectUrl
  await new Promise((r) => setTimeout(r, 1050));
  assert.deepEqual(revokedUrls, ['blob:http://localhost:5173/temp-download-1']);
});

test('6. Expired URL triggers automatic refresh, and persistent storage/network failure never reports silent success', async () => {
  const now = 1_700_000_000_000;
  let urlCalls = 0;
  let fetchCalls = 0;

  assert.equal(isPresignedDownloadExpired(new Date(now - 1000).toISOString(), now), true);
  assert.equal(isPresignedDownloadExpired(new Date(now + 60_000).toISOString(), now), false);

  // Case A: First storage fetch rejects with 403 (expired), refreshes presigned URL once and succeeds.
  const recovered = await downloadOriginalMediaFile({
    mediaId: 'asset-exp',
    getDownloadUrl: async () => {
      urlCalls += 1;
      return createDownloadMeta({
        downloadUrl: `http://localhost:9000/circleup-media/file.png?sig=v${urlCalls}`,
        originalFilename: 'sunset-original.png',
      });
    },
    fetchImpl: async () => {
      fetchCalls += 1;
      if (fetchCalls === 1) {
        return new Response('<Error><Code>AccessDenied</Code></Error>', { status: 403 });
      }
      return new Response(new Uint8Array([1, 2, 3, 4]), { status: 200 });
    },
    createObjectUrl: () => 'blob:temp-recovered',
    revokeObjectUrl: () => {},
    triggerBrowserSave: () => {},
    nowMs: () => now,
  });

  assert.equal(urlCalls, 2);
  assert.equal(fetchCalls, 2);
  assert.equal(recovered.refreshedExpiredUrl, true);
  assert.equal(recovered.filename, 'sunset-original.png');

  // Case B: Persistent HTTP 403 after refresh rejects explicitly (no silent success).
  await assert.rejects(
    async () =>
      downloadOriginalMediaFile({
        mediaId: 'asset-fail',
        getDownloadUrl: async () => createDownloadMeta(),
        fetchImpl: async () => new Response('Forbidden', { status: 403 }),
        createObjectUrl: () => 'blob:unused',
        revokeObjectUrl: () => {},
        triggerBrowserSave: () => {},
      }),
    (err: unknown) => err instanceof Error && err.message.includes('HTTP 403'),
  );

  // Case C: Network TypeError is mapped cleanly.
  const netMsg = describeDownloadFailure(new TypeError('Failed to fetch'));
  assert.equal(netMsg.title, 'Download Blocked or Network Unavailable');
});

test('7. Multiple uploaded images settling together coalesce into a single gallery refresh without duplicates', async () => {
  const controller = new AbortController();
  const readyBatches: string[][] = [];
  const pollAttemptsById = new Map<string, number>();

  await watchMediaProcessingBatch({
    mediaAssetIds: ['batch-a', 'batch-b', 'batch-a'],
    signal: controller.signal,
    initialDelayMs: 0,
    intervalMs: 0,
    maxAttempts: 4,
    getMediaDetails: async (id) => {
      const next = (pollAttemptsById.get(id) ?? 0) + 1;
      pollAttemptsById.set(id, next);
      if (next === 1) {
        return createDetail(id, { status: 'PROCESSING', scanStatus: 'SCANNING' });
      }
      return createDetail(id, { status: 'READY', scanStatus: 'CLEAN' });
    },
    onReadyAssets: (ids) => readyBatches.push(ids),
  });

  // Duplicate 'batch-a' deduplicated; both settled in tick 2 into ONE batch notification.
  assert.equal(pollAttemptsById.get('batch-a'), 2);
  assert.equal(pollAttemptsById.get('batch-b'), 2);
  assert.equal(readyBatches.length, 1);
  assert.deepEqual(readyBatches[0], ['batch-a', 'batch-b']);
  assert.equal(
    classifyMediaPollResponse(createDetail('x', { status: 'UPLOADED', scanStatus: 'PENDING' }))
      .outcome,
    'processing',
  );
});
