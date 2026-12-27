import assert from 'node:assert/strict';
import test from 'node:test';
import { createAdminApi } from '../src/services/api/adminApi';
import { buildQueryString, createApiClient, fetchGatewayHealth } from '../src/services/api/client';
import { buildGatewayUrl, readApiConfiguration, readAuthConfiguration } from '../src/services/api/config';
import { createExpenseApi } from '../src/services/api/expenseApi';
import { createGroupApi } from '../src/services/api/groupApi';
import { createMediaApi } from '../src/services/api/mediaApi';
import { ApiClientError } from '../src/types/api';

interface RecordedRequest {
  url: string;
  method: string;
  headers: Headers;
  body: string | undefined;
}

function createStubFetch(
  responder: (req: RecordedRequest, init?: RequestInit) => Promise<Response> | Response,
) {
  const calls: RecordedRequest[] = [];
  const fetchImpl: typeof fetch = async (input, init) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
    const headers = new Headers(init?.headers);
    const body = typeof init?.body === 'string' ? init.body : undefined;
    const recorded: RecordedRequest = {
      url,
      method: init?.method ?? 'GET',
      headers,
      body,
    };
    calls.push(recorded);
    return responder(recorded, init);
  };
  return { fetchImpl, calls };
}

test('readApiConfiguration and buildGatewayUrl enforce APISIX gateway base URL', () => {
  const valid = readApiConfiguration('http://localhost:9088/');
  assert.equal(valid.baseUrl, 'http://localhost:9088');
  assert.equal(valid.isConfigured, true);
  assert.equal(buildGatewayUrl('/api/v1/reports', valid.baseUrl), 'http://localhost:9088/api/v1/reports');

  const empty = readApiConfiguration('   ');
  assert.equal(empty.baseUrl, null);
  assert.equal(empty.isConfigured, false);
  assert.throws(
    () => buildGatewayUrl('/api/v1/reports', empty.baseUrl),
    (err: unknown) => err instanceof ApiClientError && err.kind === 'config' && err.code === 'GATEWAY_NOT_CONFIGURED',
  );

  const nonHttp = readApiConfiguration('ftp://localhost:9088');
  assert.equal(nonHttp.baseUrl, null);
});

test('apiClient attaches Authorization only when token is provided and forwards correlation/idempotency headers', async () => {
  const stub = createStubFetch(
    () =>
      new Response(JSON.stringify({ status: 'UP', gateway: 'apisix' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json', 'X-Correlation-Id': 'resp-corr-1' },
      }),
  );

  const request = createApiClient({
    fetchImpl: stub.fetchImpl,
    baseUrl: 'http://localhost:9088',
  });

  const health = await fetchGatewayHealth(undefined, request);
  assert.deepEqual(health, { status: 'UP', gateway: 'apisix' });
  assert.equal(stub.calls[0]?.url, 'http://localhost:9088/gateway/health');
  assert.equal(stub.calls[0]?.headers.has('Authorization'), false);

  await request('/api/v1/admin/reports', {
    method: 'GET',
    accessToken: '   ',
  });
  assert.equal(stub.calls[1]?.headers.has('Authorization'), false);

  await request('/api/v1/groups/group-1/expenses', {
    method: 'POST',
    accessToken: 'signed.jwt.value',
    idempotencyKey: 'idem-key-123',
    correlationId: 'corr-abc-999',
    body: { description: 'Dinner' },
  });
  assert.equal(stub.calls[2]?.headers.get('Authorization'), 'Bearer signed.jwt.value');
  assert.equal(stub.calls[2]?.headers.get('Idempotency-Key'), 'idem-key-123');
  assert.equal(stub.calls[2]?.headers.get('X-Correlation-Id'), 'corr-abc-999');
  assert.equal(stub.calls[2]?.headers.get('Content-Type'), 'application/json');
});

test('apiClient safely handles 204 and empty 200 responses', async () => {
  const stub = createStubFetch((_, init) => {
    if (init?.method === 'DELETE') {
      return new Response(null, { status: 204 });
    }
    return new Response('', { status: 200 });
  });

  const request = createApiClient({
    fetchImpl: stub.fetchImpl,
    baseUrl: 'http://localhost:9088',
  });

  const delResult = await request<void>('/api/v1/media/m-1', { method: 'DELETE' });
  assert.equal(delResult, undefined);

  const emptyOk = await request<void>('/api/v1/media/m-1/complete', { method: 'POST' });
  assert.equal(emptyOk, undefined);
});

test('apiClient normalizes 401, 403, 404, and 503 backend error payloads without crashing', async () => {
  const scenarios = [
    {
      status: 401,
      body: { status: 401, code: 'AUTHENTICATION_REQUIRED', message: 'Authentication is required', correlationId: 'c-401' },
      check: (err: ApiClientError) => err.isUnauthorized && err.code === 'AUTHENTICATION_REQUIRED' && err.correlationId === 'c-401',
    },
    {
      status: 403,
      body: { status: 403, code: 'ACCESS_DENIED', message: 'You do not have permission to access this resource.' },
      check: (err: ApiClientError) => err.isForbidden && err.code === 'ACCESS_DENIED',
    },
    {
      status: 404,
      body: { status: 404, error: 'Not Found', message: 'Expense not found', fieldErrors: { expenseId: 'not found' } },
      check: (err: ApiClientError) => err.isNotFound && err.fieldErrors?.expenseId === 'not found',
    },
    {
      status: 503,
      body: { status: 503, error: 'Service Unavailable', message: 'Group validation service is unavailable' },
      check: (err: ApiClientError) => err.isServiceUnavailable && err.message.includes('Group validation service'),
    },
  ];

  for (const scenario of scenarios) {
    const stub = createStubFetch(
      () =>
        new Response(JSON.stringify(scenario.body), {
          status: scenario.status,
          headers: { 'Content-Type': 'application/json' },
        }),
    );
    const request = createApiClient({
      fetchImpl: stub.fetchImpl,
      baseUrl: 'http://localhost:9088',
    });

    await assert.rejects(
      () => request('/api/v1/groups/g-1/balances'),
      (err: unknown) => err instanceof ApiClientError && err.kind === 'http' && err.status === scenario.status && scenario.check(err),
    );
  }
});

test('apiClient handles network failures, timeouts, and external aborts cleanly', async () => {
  const networkStub = createStubFetch(() => Promise.reject(new TypeError('Failed to fetch')));
  const networkClient = createApiClient({
    fetchImpl: networkStub.fetchImpl,
    baseUrl: 'http://localhost:9088',
  });
  await assert.rejects(
    () => networkClient('/gateway/health'),
    (err: unknown) => err instanceof ApiClientError && err.kind === 'network' && err.code === 'NETWORK_ERROR' && err.status === 0,
  );

  const timeoutStub = createStubFetch(
    (_req, init) =>
      new Promise((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(new DOMException('The operation was aborted.', 'AbortError'));
        });
      }),
  );
  const timeoutClient = createApiClient({
    fetchImpl: timeoutStub.fetchImpl,
    baseUrl: 'http://localhost:9088',
    defaultTimeoutMs: 25,
  });
  await assert.rejects(
    () => timeoutClient('/api/v1/admin/reports'),
    (err: unknown) => err instanceof ApiClientError && err.kind === 'timeout' && err.code === 'REQUEST_TIMEOUT' && err.status === 0,
  );

  const callerController = new AbortController();
  const abortClient = createApiClient({
    fetchImpl: timeoutStub.fetchImpl,
    baseUrl: 'http://localhost:9088',
    defaultTimeoutMs: 5000,
  });
  const pending = abortClient('/api/v1/admin/reports', { signal: callerController.signal });
  callerController.abort();
  await assert.rejects(
    () => pending,
    (err: unknown) => err instanceof ApiClientError && err.kind === 'aborted' && err.code === 'REQUEST_ABORTED',
  );
});

test('Expense, Media, and Admin API modules target exact APISIX gateway paths and query strings', async () => {
  const stub = createStubFetch(() => new Response('{}', { status: 200 }));
  const request = createApiClient({
    fetchImpl: stub.fetchImpl,
    baseUrl: 'http://localhost:9088',
  });

  const expense = createExpenseApi(request);
  const media = createMediaApi(request);
  const admin = createAdminApi(request);

  await expense.createExpense(
    'group 1',
    {
      payerUserId: 'user-1',
      description: 'Dinner',
      amountMinor: 1000,
      currency: 'INR',
      splitType: 'EQUAL',
      shares: [{ userId: 'user-1' }],
    },
    { idempotencyKey: 'exp-1', accessToken: 'tok-exp' },
  );
  await expense.getGroupBalances('group-1', { accessToken: 'tok-exp' });

  await media.listGroupMedia('group-1', { page: 1, size: 12 }, { accessToken: 'tok-med' });
  await media.deleteMedia('media-1', { accessToken: 'tok-med' });

  await admin.listReports({ status: 'PENDING', sortBy: 'priority', direction: 'DESC', page: 0, size: 20 }, { accessToken: 'tok-adm' });
  await admin.recordModerationDecision(
    'rep-1',
    { decision: 'APPROVE', reason: 'Verified fraud', enforcementInstruction: 'NONE' },
    { accessToken: 'tok-adm' },
  );

  assert.equal(stub.calls[0]?.url, 'http://localhost:9088/api/v1/groups/group%201/expenses');
  assert.equal(stub.calls[0]?.method, 'POST');
  assert.equal(stub.calls[0]?.headers.get('Idempotency-Key'), 'exp-1');
  assert.equal(stub.calls[1]?.url, 'http://localhost:9088/api/v1/groups/group-1/balances');
  assert.equal(stub.calls[2]?.url, 'http://localhost:9088/api/v1/groups/group-1/media?page=1&size=12');
  assert.equal(stub.calls[3]?.url, 'http://localhost:9088/api/v1/media/media-1');
  assert.equal(stub.calls[3]?.method, 'DELETE');
  assert.equal(
    stub.calls[4]?.url,
    'http://localhost:9088/api/v1/admin/reports?status=PENDING&sortBy=priority&direction=DESC&page=0&size=20',
  );
  assert.equal(stub.calls[5]?.url, 'http://localhost:9088/api/v1/admin/reports/rep-1/decisions');
  assert.equal(stub.calls[5]?.method, 'POST');
  assert.equal(buildQueryString({ a: '1', b: undefined, c: '' }), '?a=1');

  const groupApi = createGroupApi(request);
  await groupApi.listGroups({ accessToken: 'tok-grp' });
  await groupApi.getGroup('11111111-1111-4111-8111-111111111111', { accessToken: 'tok-grp' });
  assert.equal(stub.calls[6]?.url, 'http://localhost:9088/api/groups');
  assert.equal(stub.calls[6]?.method, 'GET');
  assert.equal(
    stub.calls[7]?.url,
    'http://localhost:9088/api/groups/11111111-1111-4111-8111-111111111111',
  );
});

test('groupApi.listGroups accepts plain JSON array and readAuthConfiguration switches mock/keycloak modes', async () => {
  const plainListStub = createStubFetch(
    () =>
      new Response(
        JSON.stringify([
          {
            id: '11111111-1111-4111-8111-111111111111',
            name: 'Plain List Group',
            owner: 'user-1',
            members: [{ uid: 'user-1', name: 'Alice', membership: 'm-1' }],
            rules: { expenses: true, photos: true },
          },
        ]),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
  );
  const groupApi = createGroupApi(
    createApiClient({ fetchImpl: plainListStub.fetchImpl, baseUrl: 'http://localhost:9088' }),
  );
  const groups = await groupApi.listGroups({ accessToken: 'tok' });
  assert.equal(Array.isArray(groups), true);
  assert.equal(groups.length, 1);
  assert.equal(groups[0]?.name, 'Plain List Group');

  const mockCfg = readAuthConfiguration({});
  assert.equal(mockCfg.mode, 'mock');
  assert.equal(mockCfg.isConfigured, true);

  const missingKc = readAuthConfiguration({ VITE_AUTH_MODE: 'keycloak' }, 'http://localhost:5173');
  assert.equal(missingKc.mode, 'keycloak');
  assert.equal(missingKc.isConfigured, false);

  const kcCfg = readAuthConfiguration(
    {
      VITE_AUTH_MODE: 'keycloak',
      VITE_KEYCLOAK_URL: 'http://localhost:8180/',
      VITE_KEYCLOAK_REALM: 'circle',
      VITE_KEYCLOAK_CLIENT_ID: 'circle-web',
    },
    'http://localhost:5173',
  );
  assert.equal(kcCfg.mode, 'keycloak');
  assert.equal(kcCfg.isConfigured, true);
  assert.equal(kcCfg.issuer, 'http://localhost:8180/realms/circle');
  assert.equal(kcCfg.redirectUri, 'http://localhost:5173/login');
});
