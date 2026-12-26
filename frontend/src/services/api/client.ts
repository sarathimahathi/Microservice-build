import { API_CONFIG, buildGatewayUrl } from './config';
import {
  ApiClientError,
  type ApiErrorPayload,
  type ApiRequestOptions,
  type GatewayHealthResponse,
} from '../../types/api';

export type QueryParamValue = string | number | boolean | null | undefined;

export interface ApiClientDependencies {
  fetchImpl?: typeof fetch;
  baseUrl?: string | null;
  defaultTimeoutMs?: number;
  getAccessToken?: () => string | null;
  onUnauthorized?: (error: ApiClientError) => void;
}

interface GlobalApiAuthHandlers {
  getAccessToken?: () => string | null;
  onUnauthorized?: (error: ApiClientError) => void;
}

let activeGlobalAuthHandlers: GlobalApiAuthHandlers = {};

/**
 * Registers or clears the active in-memory auth token supplier and 401 handler
 * used by the shared APISIX API client.
 */
export function configureApiAuthHandlers(handlers: GlobalApiAuthHandlers | null): void {
  activeGlobalAuthHandlers = handlers ?? {};
}

function resolveRequestBody(body: ApiRequestOptions['body'], headers: Headers): BodyInit | undefined {
  if (body === undefined || body === null) {
    return undefined;
  }
  if (
    typeof body === 'string' ||
    body instanceof FormData ||
    body instanceof Blob ||
    body instanceof URLSearchParams ||
    body instanceof ArrayBuffer ||
    body instanceof ReadableStream
  ) {
    return body;
  }
  if (!headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  return JSON.stringify(body);
}

function safeParseJson(rawText: string): unknown {
  const trimmed = rawText.trim();
  if (!trimmed) {
    return undefined;
  }
  return JSON.parse(trimmed) as unknown;
}

function isErrorPayload(value: unknown): value is ApiErrorPayload {
  return typeof value === 'object' && value !== null;
}

function createAbortLink(
  externalSignal: AbortSignal | undefined,
  timeoutMs: number,
): {
  signal: AbortSignal;
  wasTimedOut: () => boolean;
  cleanup: () => void;
} {
  const controller = new AbortController();
  let timedOut = false;

  const onExternalAbort = () => {
    controller.abort();
  };

  if (externalSignal) {
    if (externalSignal.aborted) {
      controller.abort();
    } else {
      externalSignal.addEventListener('abort', onExternalAbort, { once: true });
    }
  }

  const timerId =
    timeoutMs > 0
      ? globalThis.setTimeout(() => {
          timedOut = true;
          controller.abort();
        }, timeoutMs)
      : undefined;

  return {
    signal: controller.signal,
    wasTimedOut: () => timedOut,
    cleanup: () => {
      if (timerId !== undefined) {
        globalThis.clearTimeout(timerId);
      }
      if (externalSignal) {
        externalSignal.removeEventListener('abort', onExternalAbort);
      }
    },
  };
}

export function buildQueryString(params?: object): string {
  if (!params) {
    return '';
  }
  const searchParams = new URLSearchParams();
  for (const [key, value] of Object.entries(params as Record<string, unknown>)) {
    if (value === undefined || value === null || value === '') {
      continue;
    }
    if (typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean') {
      searchParams.set(key, String(value));
    }
  }
  const query = searchParams.toString();
  return query ? `?${query}` : '';
}

export function createApiClient(deps: ApiClientDependencies = {}) {
  const fetchImpl = deps.fetchImpl ?? globalThis.fetch.bind(globalThis);
  const configuredBaseUrl = deps.baseUrl !== undefined ? deps.baseUrl : API_CONFIG.baseUrl;
  const fallbackTimeoutMs = deps.defaultTimeoutMs ?? API_CONFIG.defaultTimeoutMs;

  return async function request<TResponse>(
    path: string,
    options: ApiRequestOptions = {},
  ): Promise<TResponse> {
    const {
      accessToken,
      idempotencyKey,
      correlationId,
      timeoutMs = fallbackTimeoutMs,
      signal: externalSignal,
      headers: customHeaders,
      body,
      ...init
    } = options;

    const targetUrl = buildGatewayUrl(path, configuredBaseUrl);
    const headers = new Headers(customHeaders);
    const serializedBody = resolveRequestBody(body, headers);

    const normalizedToken =
      accessToken !== undefined
        ? accessToken.trim()
        : (deps.getAccessToken?.() ?? activeGlobalAuthHandlers.getAccessToken?.() ?? '')?.trim();
    if (normalizedToken) {
      headers.set('Authorization', `Bearer ${normalizedToken}`);
    }

    const normalizedIdempotencyKey = idempotencyKey?.trim();
    if (normalizedIdempotencyKey) {
      headers.set('Idempotency-Key', normalizedIdempotencyKey);
    }

    const normalizedCorrelationId = correlationId?.trim();
    if (normalizedCorrelationId) {
      headers.set('X-Correlation-Id', normalizedCorrelationId);
    }

    const abortLink = createAbortLink(externalSignal ?? undefined, timeoutMs);

    let response: Response;
    try {
      response = await fetchImpl(targetUrl, {
        ...init,
        body: serializedBody,
        headers,
        signal: abortLink.signal,
      });
    } catch (error) {
      if (abortLink.wasTimedOut()) {
        throw new ApiClientError('Gateway request timed out.', 0, {
          kind: 'timeout',
          code: 'REQUEST_TIMEOUT',
          path,
          cause: error,
        });
      }
      if (
        (error instanceof DOMException && error.name === 'AbortError') ||
        (error instanceof Error && error.name === 'AbortError') ||
        externalSignal?.aborted
      ) {
        throw new ApiClientError('Request was cancelled.', 0, {
          kind: 'aborted',
          code: 'REQUEST_ABORTED',
          path,
          cause: error,
        });
      }
      throw new ApiClientError('Unable to reach the APISIX API gateway.', 0, {
        kind: 'network',
        code: 'NETWORK_ERROR',
        path,
        cause: error,
      });
    } finally {
      abortLink.cleanup();
    }

    const responseCorrelationId = response.headers.get('X-Correlation-Id') ?? undefined;
    const rawBody = await response.text();

    let parsedBody: unknown;
    try {
      parsedBody = safeParseJson(rawBody);
    } catch (error) {
      if (!response.ok) {
        throw new ApiClientError(`Gateway request failed with HTTP ${response.status}.`, response.status, {
          kind: 'http',
          path,
          correlationId: responseCorrelationId,
          cause: error,
        });
      }
      throw new ApiClientError('Received malformed JSON response from gateway.', response.status, {
        kind: 'parse',
        code: 'INVALID_RESPONSE_JSON',
        path,
        correlationId: responseCorrelationId,
        cause: error,
      });
    }

    if (!response.ok) {
      const payload = isErrorPayload(parsedBody) ? parsedBody : undefined;
      const clientError = new ApiClientError(
        payload?.message || `Gateway request failed with HTTP ${response.status}.`,
        response.status,
        {
          kind: 'http',
          code: payload?.code,
          path: payload?.path ?? path,
          correlationId: payload?.correlationId ?? responseCorrelationId,
          fieldErrors: payload?.fieldErrors ?? payload?.details,
          payload,
        },
      );
      if (response.status === 401 && accessToken === undefined) {
        if (deps.onUnauthorized) {
          deps.onUnauthorized(clientError);
        } else {
          activeGlobalAuthHandlers.onUnauthorized?.(clientError);
        }
      }
      throw clientError;
    }

    if (response.status === 204 || parsedBody === undefined) {
      return undefined as TResponse;
    }

    return parsedBody as TResponse;
  };
}

/**
 * Shared HTTP client targeting the APISIX API gateway.
 * Preserves bearer Authorization headers, Idempotency-Key, and X-Correlation-Id
 * without trusting or emitting client identity spoofing headers.
 */
export const apiRequest = createApiClient();

export function fetchGatewayHealth(
  signal?: AbortSignal,
  requestFn: typeof apiRequest = apiRequest,
): Promise<GatewayHealthResponse> {
  return requestFn<GatewayHealthResponse>('/gateway/health', {
    method: 'GET',
    accessToken: '',
    signal,
  });
}
