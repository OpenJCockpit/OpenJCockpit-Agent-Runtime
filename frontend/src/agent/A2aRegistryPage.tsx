import { Link } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import {
  EmptyState,
  ListRow,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusMessage,
} from '@openjcockpit/ui';
import { ResourcesPage } from '../resources/ResourcesPage';
import { RuntimeQuery } from '../RuntimeQuery';
import type { PublishedAgent, Settings } from '../types';
import { useRuntimePaths, useRuntimeQuery } from '../useRuntime';

/** Agents others can call here, and agents elsewhere. */
export function A2aRegistryPage() {
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  const published = useRuntimeQuery<PublishedAgent[]>('published-agents');
  const settings = useRuntimeQuery<Settings>('settings').data;
  return (
    <>
      <Panel>
        <PanelHeader>
          <PanelTitle>{t('a2a.published')}</PanelTitle>
        </PanelHeader>
        <PanelBody>
          <StatusMessage>
            {settings?.a2a === false ? t('agent.a2aOff') : t('a2a.publishedHint')}
          </StatusMessage>
          <RuntimeQuery
            query={published}
            loadFailed={t('resource.listFailed')}
            isEmpty={(agents) => !agents.some((agent) => agent.a2a)}
            empty={<EmptyState title={t('a2a.none')} />}
          >
            {(agents) =>
              agents
                .filter((agent) => agent.a2a)
                .map(({ agentId, description }) => (
                  <ListRow key={agentId}>
                    <div>
                      <Link to={paths.agentTab(agentId, 'a2a')}>{agentId}</Link>
                      <small>{description}</small>
                      <small>{`${settings?.a2aBaseUrl ?? ''}/a2a/${agentId}`}</small>
                    </div>
                  </ListRow>
                ))
            }
          </RuntimeQuery>
        </PanelBody>
      </Panel>
      <ResourcesPage kind="a2a-agents" />
    </>
  );
}
