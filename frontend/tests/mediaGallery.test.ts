import assert from 'node:assert/strict';
import test from 'node:test';
import {
  canEditOrDeleteMedia,
  describeMediaApiError,
  formatBytes,
  MAX_MEDIA_FILE_SIZE_BYTES,
  pickPreferredThumbnailUrl,
  validateCaptionInput,
  validateCreateAlbumDraft,
  validateMediaGroupId,
  validateUploadSelection,
  validateUuidInput,
} from '../src/features/media/mediaValidation';
import {
  buildPresignedPostFormData,
  isUploadIntentExpired,
  PresignedUploadError,
  uploadFileToPresignedTarget,
} from '../src/features/media/presignedUpload';
import { fetchPreferredThumbnailMap } from '../src/features/media/thumbnailLoader';
import { ApiClientError } from '../src/types/api';
import type { UploadIntentResponse } from '../src/types/media';

function createSampleIntent(overrides: Partial<UploadIntentResponse> = {}): UploadIntentResponse {
  return {
    uploadSessionId: '22222222-2222-4222-8222-000000000001',
    mediaAssetId: '11111111-1111-4111-8111-000000000001',
    groupId: 'group-alpha_1',
    status: 'INITIATED',
    mediaStatus: 'PENDING_UPLOAD',
    expectedContentType: 'image/png',
    expectedSizeBytes: 2048,
    uploadUrl: 'http://localhost:9000/circleup-media',
    uploadMethod: 'POST',
    formFields: {
      key: 'groups/group-alpha_1/photo.png',
      'Content-Type': 'image/png',
      policy: 'base64-policy',
      'x-amz-signature': 'sig-123',
    },
    expiresAt: new Date(Date.now() + 180_000).toISOString(),
    createdAt: new Date().toISOString(),
    ...overrides,
  };
}

test('validateMediaGroupId enforces Media Service SAFE_GROUP_ID_PATTERN and 100-char limit', () => {
  assert.equal(validateMediaGroupId('  '), 'Group ID is required.');
  assert.equal(
    validateMediaGroupId('a'.repeat(101)),
    'Group ID must not exceed 100 characters.',
  );
  assert.equal(
    validateMediaGroupId('bad/group id'),
    'Group ID may contain only letters, digits, hyphens (-), and underscores (_).',
  );
  assert.equal(validateMediaGroupId('trip-2026_goa'), null);
});

test('validateUploadSelection enforces MIME type, extension match, filename safety, 10MB cap, and caption length', () => {
  const valid = validateUploadSelection(
    'group-1',
    { name: 'receipt.jpg', size: 1024, type: 'image/jpeg' },
    '  Dinner bill  ',
  );
  assert.equal(Object.keys(valid.errors).length, 0);
  assert.deepEqual(valid.value, {
    originalFilename: 'receipt.jpg',
    contentType: 'image/jpeg',
    expectedSizeBytes: 1024,
    caption: 'Dinner bill',
  });

  const tooLarge = validateUploadSelection(
    'group-1',
    { name: 'huge.png', size: MAX_MEDIA_FILE_SIZE_BYTES + 1, type: 'image/png' },
    '',
  );
  assert.equal(Boolean(tooLarge.errors.file?.includes('10 MB maximum limit')), true);

  const wrongMime = validateUploadSelection(
    'group-1',
    { name: 'vector.svg', size: 512, type: 'image/svg+xml' },
    '',
  );
  assert.equal(Boolean(wrongMime.errors.file?.includes('Unsupported extension')), true);

  const mismatch = validateUploadSelection(
    'group-1',
    { name: 'photo.png', size: 512, type: 'image/jpeg' },
    '',
  );
  assert.equal(Boolean(mismatch.errors.file?.includes('does not match content type')), true);

  const traversal = validateUploadSelection(
    'group-1',
    { name: '../secret.png', size: 512, type: 'image/png' },
    '',
  );
  assert.equal(Boolean(traversal.errors.file?.includes('path separators or traversal')), true);

  const longCaption = validateUploadSelection(
    'group-1',
    { name: 'ok.gif', size: 256, type: 'image/gif' },
    'x'.repeat(501),
  );
  assert.equal(longCaption.errors.caption, 'Caption must not exceed 500 characters.');
});

test('validateCreateAlbumDraft, validateCaptionInput, validateUuidInput, and formatBytes enforce contract rules', () => {
  const badAlbum = validateCreateAlbumDraft('group-1', '   ', 'd'.repeat(501));
  assert.equal(badAlbum.errors.name, 'Album name is required.');
  assert.equal(badAlbum.errors.description, 'Album description must not exceed 500 characters.');

  const okAlbum = validateCreateAlbumDraft('group-1', '  Weekend Trip  ', '   ');
  assert.deepEqual(okAlbum.value, { name: 'Weekend Trip', description: null });

  assert.deepEqual(validateCaptionInput('   '), { value: null, error: null });
  assert.equal(
    validateUuidInput('not-a-uuid', 'Album ID'),
    'Album ID must be a valid UUID (e.g. 11111111-1111-4111-8111-000000000001).',
  );
  assert.equal(validateUuidInput('11111111-1111-4111-8111-000000000001'), null);

  assert.equal(formatBytes(512), '512 B');
  assert.equal(formatBytes(10 * 1024 * 1024), '10.0 MB');
  assert.equal(canEditOrDeleteMedia('READY', 'CLEAN'), true);
  assert.equal(canEditOrDeleteMedia('PROCESSING', 'PENDING'), false);
  assert.equal(canEditOrDeleteMedia('MODERATED_REMOVED', 'CLEAN'), false);
});

test('buildPresignedPostFormData preserves signed MinIO field order and places file last', () => {
  const file = new Blob(['png-bytes'], { type: 'image/png' });
  const formData = buildPresignedPostFormData(
    {
      key: 'groups/g1/asset.png',
      'Content-Type': 'image/png',
      policy: 'encoded-policy',
      file: 'should-be-ignored',
    },
    file,
    'asset.png',
  );

  const keys = Array.from(formData.keys());
  assert.deepEqual(keys, ['key', 'Content-Type', 'policy', 'file']);
  assert.equal(formData.get('key'), 'groups/g1/asset.png');
  assert.equal(formData.get('Content-Type'), 'image/png');
});

test('uploadFileToPresignedTarget rejects expired presigned URLs before issuing storage request', async () => {
  const nowMs = Date.UTC(2026, 11, 25, 12, 0, 0);
  assert.equal(isUploadIntentExpired('2026-12-25T12:00:02Z', nowMs), true);
  assert.equal(isUploadIntentExpired('2026-12-25T12:02:00Z', nowMs), false);

  let called = false;
  const intent = createSampleIntent({ expiresAt: '2026-12-25T12:00:01Z' });
  const file = new File([new Uint8Array([137, 80, 78, 71])], 'sample.png', { type: 'image/png' });

  await assert.rejects(
    () =>
      uploadFileToPresignedTarget({
        intent,
        file,
        nowMs,
        fetchImpl: async () => {
          called = true;
          return new Response(null, { status: 204 });
        },
      }),
    (err: unknown) => err instanceof PresignedUploadError && err.code === 'expired',
  );
  assert.equal(called, false);
});

test('uploadFileToPresignedTarget posts FormData directly to MinIO without APISIX Authorization header', async () => {
  const intent = createSampleIntent({ expiresAt: new Date(Date.now() + 120_000).toISOString() });
  const file = new File([new Uint8Array([137, 80, 78, 71])], 'sample.png', { type: 'image/png' });

  let capturedUrl = '';
  let capturedInit: RequestInit | undefined;

  await uploadFileToPresignedTarget({
    intent,
    file,
    fetchImpl: async (input, init) => {
      capturedUrl = String(input);
      capturedInit = init;
      return new Response(null, { status: 204 });
    },
  });

  assert.equal(capturedUrl, intent.uploadUrl);
  assert.equal(capturedInit?.method, 'POST');
  assert.equal(capturedInit?.headers, undefined);
  assert.equal(capturedInit?.body instanceof FormData, true);
});

test('uploadFileToPresignedTarget parses S3 XML error responses cleanly without swallowing failure', async () => {
  const intent = createSampleIntent({ expiresAt: new Date(Date.now() + 120_000).toISOString() });
  const file = new File([new Uint8Array([1, 2, 3])], 'sample.png', { type: 'image/png' });

  await assert.rejects(
    () =>
      uploadFileToPresignedTarget({
        intent,
        file,
        fetchImpl: async () =>
          new Response('<Error><Code>AccessDenied</Code><Message>Policy expired</Message></Error>', {
            status: 403,
          }),
      }),
    (err: unknown) =>
      err instanceof PresignedUploadError &&
      err.code === 'expired' &&
      err.message.includes('Policy expired'),
  );
});

test('pickPreferredThumbnailUrl and fetchPreferredThumbnailMap filter unsafe URLs and resolve variants', async () => {
  assert.equal(
    pickPreferredThumbnailUrl([
      { variant: 'SMALL', url: 'javascript:alert(1)' },
      { variant: 'LARGE', url: 'https://minio.local/large.jpg' },
      { variant: 'MEDIUM', url: 'http://localhost:9000/circleup-media/medium.jpg' },
    ]),
    'http://localhost:9000/circleup-media/medium.jpg',
  );

  const map = await fetchPreferredThumbnailMap(
    [
      { mediaAssetId: 'm1', availableThumbnailVariants: ['SMALL', 'MEDIUM'] },
      { mediaAssetId: 'm2', availableThumbnailVariants: [] },
      { mediaAssetId: 'm3', availableThumbnailVariants: ['SMALL'] },
    ],
    undefined,
    async (mediaId) => {
      if (mediaId === 'm3') {
        throw new Error('temporary thumbnail fetch error');
      }
      return {
        mediaAssetId: mediaId,
        groupId: 'g1',
        expiresInSeconds: 120,
        expiresAt: new Date(Date.now() + 120_000).toISOString(),
        thumbnails: [
          {
            variant: 'MEDIUM',
            contentType: 'image/jpeg',
            width: 480,
            height: 360,
            sizeBytes: 12000,
            url: 'http://localhost:9000/circleup-media/thumb-m1.jpg',
            expiresAt: new Date(Date.now() + 120_000).toISOString(),
          },
        ],
      };
    },
  );

  assert.deepEqual(map, {
    m1: 'http://localhost:9000/circleup-media/thumb-m1.jpg',
  });
});

test('describeMediaApiError distinguishes 401, 403, 410, 413, and 503 fail-closed responses', () => {
  const unauth = describeMediaApiError(new ApiClientError('Unauthorized', 401));
  assert.equal(unauth.title, 'Authentication Required (HTTP 401)');
  assert.equal(unauth.isBoundaryUnavailable, true);

  const boundary = describeMediaApiError(new ApiClientError('Unavailable', 503));
  assert.equal(boundary.title, 'Service Boundary Unavailable (HTTP 503)');
  assert.equal(boundary.isBoundaryUnavailable, true);

  const expired = describeMediaApiError(new ApiClientError('Expired session', 410));
  assert.equal(expired.title, 'Upload Session Expired (HTTP 410)');
  assert.equal(expired.isBoundaryUnavailable, false);

  const quota = describeMediaApiError(new ApiClientError('Quota exceeded', 413));
  assert.equal(quota.title, 'Storage Quota or Size Limit Exceeded (HTTP 413)');
});
