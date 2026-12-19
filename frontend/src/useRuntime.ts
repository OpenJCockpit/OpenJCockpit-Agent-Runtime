import { useMemo } from 'react';
import { useParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest, apiRequestVoid } from '@openjcockpit/api';
import { ADMIN_PERMISSION, useCan } from '@openjcockpit/hub-contract';
import type { Section } from './sections';
import type { RuntimeInfo } from './types';

/** Where the dashboard lists all runtimes. */
export const RUNTIMES_PATH = '/runtime-management';

/** Last URL segment of the form for something new; not a valid id, so it hides none. */
export const NEW_SEGMENT = '_new';

/**
 * This runtime's pages and API. In the dashboard the URL names the runtime and requests go through the platform;
 * opened on the runtime itself there is no id and the API is on the same host.
 */
export function useRuntimePaths() {
  const { runtimeId } = useParams();
  return useMemo(() => {
    const ui = runtimeId ? `${RUNTIMES_PATH}/${runtimeId}` : '';
    return {
      runtimeId,
      api: runtimeId ? `/api/agent-runtimes/${runtimeId}/management` : '/api/management',
      dashboard: ui || '/',
      list: (section: Section) => `${ui}/${section}`,
      create: (section: Section) => `${ui}/${section}/${NEW_SEGMENT}`,
      detail: (section: Section, id: string) => `${ui}/${section}/${id}`,
      agentTab: (id: string, tab: string) => `${ui}/agent-bindings/${id}/${tab}`,
    };
  }, [runtimeId]);
}

/** Reads `path` of this runtime's API; null reads nothing. */
export function useRuntimeQuery<T>(
  path: string | null,
  refetchInterval?: (data: T | undefined) => number | false,
) {
  const { api } = useRuntimePaths();
  return useQuery<T>({
    queryKey: ['agent-runtime', api, path],
    enabled: path !== null,
    queryFn: ({ signal }) =>
      apiRequest<T>(`${api}/${path}`, { signal, errorMessage: 'Not loaded' }),
    refetchInterval: refetchInterval && ((query) => refetchInterval(query.state.data)),
  });
}

/** Changes something on the runtime and reloads what is on the screen, also after a refusal: it may be outdated. */
export function useRuntimeSend() {
  const { api } = useRuntimePaths();
  const client = useQueryClient();
  return useMemo(() => {
    const reload = (except?: string) =>
      client.invalidateQueries({
        queryKey: ['agent-runtime', api],
        predicate: (query) => query.queryKey[2] !== except,
      });
    return {
      send: async <T>(method: 'POST' | 'PUT', path: string, body: object = {}): Promise<T> => {
        try {
          return await apiRequest<T>(`${api}/${path}`, { method, body, errorMessage: 'Failed' });
        } finally {
          await reload();
        }
      },
      remove: async (path: string, revision: string | null): Promise<void> => {
        await apiRequestVoid(`${api}/${path}${revision ? `?revision=${revision}` : ''}`, {
          method: 'DELETE',
          errorMessage: 'Not deleted',
        });
        await reload(path);
      },
    };
  }, [api, client]);
}

export function useRuntimeInfo() {
  return useRuntimeQuery<RuntimeInfo>('info');
}

export function useAdmin(): boolean {
  return useCan(ADMIN_PERMISSION);
}

/** Whether the user may change files: an admin, on a runtime whose files are writable. The runtime enforces both. */
export function useWriteAccess(): boolean {
  const admin = useAdmin();
  return useRuntimeInfo().data?.writable === true && admin;
}
