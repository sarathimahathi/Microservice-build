export type ApiErrorKind = 'http' | 'network' | 'timeout' | 'aborted' | 'config' | 'parse';

export interface ApiErrorPayload {
  timestamp?: string;
  status?: number;
  error?: string;
  code?: string;
  message?: string;
  path?: string;
  correlationId?: string;
  fieldErrors?: Record<string, string>;
  details?: Record<string, string>;
}

export class ApiClientError extends Error {
  readonly kind: ApiErrorKind;
  readonly status: number;
  readonly code?: string;
  readonly path?: string;
  readonly correlationId?: string;
  readonly fieldErrors?: Record<string, string>;
  readonly payload?: ApiErrorPayload;

  constructor(
    message: string,
    status: number,
    options?: {
      kind?: ApiErrorKind;
      code?: string;
      path?: string;
      correlationId?: string;
      fieldErrors?: Record<string, string>;
      payload?: ApiErrorPayload;
      cause?: unknown;
    },
  ) {
    super(message, options?.cause !== undefined ? { cause: options.cause } : undefined);
    this.name = 'ApiClientError';
    this.kind = options?.kind ?? (status >= 400 ? 'http' : 'network');
    this.status = status;
    this.code = options?.code;
    this.path = options?.path;
    this.correlationId = options?.correlationId;
    this.fieldErrors = options?.fieldErrors;
    this.payload = options?.payload;
  }

  get isUnauthorized(): boolean {
    return this.status === 401;
  }

  get isForbidden(): boolean {
    return this.status === 403;
  }

  get isNotFound(): boolean {
    return this.status === 404;
  }

  get isServiceUnavailable(): boolean {
    return this.status === 503;
  }
}

export interface GatewayHealthResponse {
  status: string;
  gateway?: string;
}

export interface ApiCallContext {
  accessToken?: string;
  correlationId?: string;
  timeoutMs?: number;
  signal?: AbortSignal;
}

export interface IdempotentApiCallContext extends ApiCallContext {
  idempotencyKey: string;
}

export interface ApiRequestOptions extends Omit<RequestInit, 'headers' | 'body'> {
  accessToken?: string;
  idempotencyKey?: string;
  correlationId?: string;
  timeoutMs?: number;
  body?: BodyInit | object | null;
  headers?: Record<string, string>;
}

export interface PaginationParams {
  page?: number;
  size?: number;
}
