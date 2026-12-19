import type { AppDefinition } from '@openjcockpit/hub-contract';

/**
 * Management of one agent runtime. It has no menu entry of its own: the dashboard's Runtime Management page mounts the
 * routes below `<route>/:runtimeId/*`. Every signed-in user may read; the pages hide write actions from non-admins.
 */
export const agentRuntimeApp: AppDefinition = {
  id: 'agentRuntime',
  labelKey: 'agentRuntime:title',
  icon: 'cube',
  route: '/runtime-management',
  order: 0,
  requiredPermissions: [],
  showInNav: false,
  loadRoutes: () => import('./agentRuntimeRoutes').then((m) => m.agentRuntimeRoutes),
};
