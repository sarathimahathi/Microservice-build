/**
 * Normalizes and validates an HTTP(S) base URL read from Vite environment variables.
 * Returns null when unconfigured so the UI can display an explicit configuration state
 * instead of silently falling back to a direct backend port.
 */
export function normalizeBaseUrl(rawValue: string | undefined): string | null {
  if (!rawValue) {
    return null;
  }
  const trimmed = rawValue.trim().replace(/\/+$/, '');
  if (!trimmed) {
    return null;
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return null;
    }
    return parsed.toString().replace(/\/+$/, '');
  } catch {
    return null;
  }
}
