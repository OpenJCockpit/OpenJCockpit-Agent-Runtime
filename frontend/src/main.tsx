import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createHashRouter, RouterProvider } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import '@openjcockpit/ui/styles.scss';
import {
  ADMIN_PERMISSION,
  HubHeaderContext,
  HubSessionContext,
  type HubSession,
} from '@openjcockpit/hub-contract';
import { createI18n, detectLocale, I18nProvider } from '@openjcockpit/i18n';
import { agentRuntimeApp } from './agentRuntimeApp';
// Keeps the app entry (and so the contract import) reachable for the shared-dependency crawl.
import './app-entry';

// The frontend on the runtime itself (/management-ui/), without the dashboard and so without a sign-in: it only gets
// data from a runtime that runs without Keycloak. The session below grants nothing; the runtime checks every request.
const session: HubSession = {
  sessionId: 'standalone',
  user: undefined,
  permissions: [ADMIN_PERMISSION],
  has: (permission) => permission === ADMIN_PERMISSION,
  getToken: () => Promise.resolve(undefined),
  signOut: () => Promise.resolve(),
};

const routes = await agentRuntimeApp.loadRoutes();
const router = createHashRouter([{ path: '/*', children: routes }]);
const i18n = createI18n({ locale: detectLocale(), resources: {} });
const queryClient = new QueryClient();

createRoot(document.getElementById('root') as HTMLElement).render(
  <StrictMode>
    <I18nProvider i18n={i18n}>
      <QueryClientProvider client={queryClient}>
        <HubSessionContext.Provider value={session}>
          {/* No header: the tabs are all the navigation there is. */}
          <HubHeaderContext.Provider value={<></>}>
            <RouterProvider router={router} />
          </HubHeaderContext.Provider>
        </HubSessionContext.Provider>
      </QueryClientProvider>
    </I18nProvider>
  </StrictMode>,
);
