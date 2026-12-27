import { ApiClientError } from '../../types/api';
import { normalizeBaseUrl } from '../../utils/env';

export interface ApiConfiguration {
  readonly baseUrl: string | null;
  readonly rawBaseUrl: string;
  readonly isConfigured: boolean;
  readonly defaultTimeoutMs: number;
}

const DEFAULT_REQUEST_TIMEOUT_MS = 15_000;

export function readApiConfiguration(
  rawValue: string | undefined = import.meta.env?.VITE_API_BASE_URL,
): ApiConfiguration {
  const rawBaseUrl = (rawValue ?? '').trim();
  const baseUrl = normalizeBaseUrl(rawBaseUrl);
  return {
    baseUrl,
    rawBaseUrl,
    isConfigured: baseUrl !== null,
    defaultTimeoutMs: DEFAULT_REQUEST_TIMEOUT_MS,
  };
}

export const API_CONFIG: ApiConfiguration = readApiConfiguration();

export function buildGatewayUrl(path: string, baseUrl: string | null = API_CONFIG.baseUrl): string {
  if (!baseUrl) {
    throw new ApiClientError(
      'VITE_API_BASE_URL is not configured. Set it to the APISIX gateway URL in member2-frontend/.env.',
      0,
      {
        kind: 'config',
        code: 'GATEWAY_NOT_CONFIGURED',
        path,
      },
    );
  }
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  return `${baseUrl}${normalizedPath}`;
}
