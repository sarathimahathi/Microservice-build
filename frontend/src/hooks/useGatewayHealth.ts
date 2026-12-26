import { useCallback, useEffect, useState } from 'react';
import { fetchGatewayHealth } from '@/services/api/client';
import { API_CONFIG } from '@/services/api/config';
import { ApiClientError, type GatewayHealthResponse } from '@/types/api';

export type GatewayProbeState =
  | { status: 'loading' }
  | { status: 'connected'; data: GatewayHealthResponse }
  | { status: 'disconnected'; message: string };

export function useGatewayHealth() {
  const [state, setState] = useState<GatewayProbeState>(() =>
    API_CONFIG.isConfigured
      ? { status: 'loading' }
      : {
          status: 'disconnected',
          message: 'Gateway base URL is not configured.',
        },
  );

  const checkGateway = useCallback(async (signal?: AbortSignal) => {
    if (!API_CONFIG.isConfigured) {
      setState({
        status: 'disconnected',
        message: 'Gateway base URL is not configured.',
      });
      return;
    }

    setState({ status: 'loading' });
    try {
      const data = await fetchGatewayHealth(signal);
      if (signal?.aborted) {
        return;
      }
      if (data.status.toUpperCase() === 'UP') {
        setState({ status: 'connected', data });
      } else {
        setState({
          status: 'disconnected',
          message: 'Gateway reported a non-ready status.',
        });
      }
    } catch (error) {
      if (
        (error instanceof ApiClientError && error.kind === 'aborted') ||
        (error instanceof DOMException && error.name === 'AbortError')
      ) {
        return;
      }
      setState({
        status: 'disconnected',
        message: 'Unable to reach the APISIX API gateway.',
      });
    }
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    void checkGateway(controller.signal);
    return () => controller.abort();
  }, [checkGateway]);

  return { state, checkGateway };
}
