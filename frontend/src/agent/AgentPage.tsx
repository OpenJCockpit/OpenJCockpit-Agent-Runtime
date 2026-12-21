import { Link, NavLink, useParams } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import {
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusMessage,
  TabNav,
  cx,
  tabActiveClass,
  tabClass,
} from '@openjcockpit/ui';
import styles from '../form/Form.module.scss';
import { ExecutionList } from '../monitoring/ExecutionList';
import { ActiveChip } from '../resources/chips';
import { CommonFields } from '../resources/CommonFields';
import { AGENT_FIELDS, type Field } from '../resources/resourceFields';
import { SpecFields } from '../resources/SpecFields';
import { UsedBy } from '../resources/UsedBy';
import { useResourceEditor } from '../resources/useResourceEditor';
import { RuntimeQuery } from '../RuntimeQuery';
import shellStyles from '../RuntimeShell/RuntimeShell.module.scss';
import type { ResourceView, Settings } from '../types';
import { useRuntimePaths, useRuntimeQuery } from '../useRuntime';
import { InstructionsTab } from './InstructionsTab';
import { TestTab } from './TestTab';
import { VersionsTab } from './VersionsTab';

type SettingsTab = keyof typeof AGENT_FIELDS;

const TABS = [
  'general',
  'instructions',
  'model',
  'skills',
  'mcp-servers',
  'tools',
  'guardrails',
  'policies',
  'execution',
  'a2a',
  'versions',
  'test',
  'history',
] as const;
type Tab = (typeof TABS)[number];

const isSettingsTab = (tab: Tab): tab is SettingsTab => tab in AGENT_FIELDS;
const ALL_FIELDS: Field[] = Object.values(AGENT_FIELDS).flat();

/** Everything about one agent: its settings, publishing it, trying it out and what it did. */
export function AgentPage() {
  const { resourceId = '' } = useParams();
  const { t } = useTranslation('agentRuntime');
  const view = useRuntimeQuery<ResourceView>(`resources/agent-bindings/${resourceId}`);
  return (
    <RuntimeQuery query={view} loadFailed={t('resource.loadFailed')}>
      {(loaded) => <AgentEditor key={resourceId} view={loaded} />}
    </RuntimeQuery>
  );
}

const tabState = ({ isActive }: { isActive: boolean }) => cx(tabClass, isActive && tabActiveClass);

/** Holds the unsaved settings, so they survive a change of tab. */
function AgentEditor({ view }: { view: ResourceView }) {
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  const params = useParams();
  const tab = TABS.find((known) => known === params.tab) ?? 'general';
  const { draft, canWrite, onSubmit, notices, buttons } = useResourceEditor(view, ALL_FIELDS);
  const { id, metadata, spec } = view.resource;

  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>
          {metadata.displayName ?? id} <ActiveChip id={id} />
        </PanelTitle>
        <Link to={paths.list('agent-bindings')}>{t('editor.backToList')}</Link>
      </PanelHeader>
      <PanelBody>
        <TabNav className={shellStyles.tabs} aria-label={t('agent.tabs')}>
          {TABS.map((name) => (
            <NavLink key={name} to={paths.agentTab(id, name)} className={tabState}>
              {t(`agentTabs.${name}`)}
            </NavLink>
          ))}
        </TabNav>
        {draft.dirty && !isSettingsTab(tab) && (
          <StatusMessage variant="error">{t('agent.unsaved')}</StatusMessage>
        )}
      </PanelBody>
      {isSettingsTab(tab) && (
        <PanelBody as="form" onSubmit={onSubmit}>
          {notices}
          <fieldset className={styles.plain} disabled={!canWrite} key={`${tab}:${draft.formKey}`}>
            {tab === 'general' && (
              <CommonFields metadata={draft.value.metadata} onChange={draft.changeMetadata} />
            )}
            {tab === 'a2a' && <A2aAddress id={id} />}
            <SpecFields
              fields={AGENT_FIELDS[tab]}
              spec={draft.value.spec}
              onChange={draft.changeSpec}
            />
          </fieldset>
          {buttons}
          <UsedBy users={view.usedBy} />
        </PanelBody>
      )}
      {tab === 'instructions' && <InstructionsTab agentRef={String(spec?.agentRef)} />}
      {tab === 'versions' && <VersionsTab id={id} />}
      {tab === 'test' && <TestTab id={id} tenants={metadata.tenants} />}
      {tab === 'history' && (
        <PanelBody>
          <ExecutionList agent={id} />
        </PanelBody>
      )}
    </Panel>
  );
}

function A2aAddress({ id }: { id: string }) {
  const { t } = useTranslation('agentRuntime');
  const settings = useRuntimeQuery<Settings>('settings').data;
  if (!settings) return null;
  const address = `${settings.a2aBaseUrl ?? ''}/a2a/${id}/.well-known/agent-card.json`;
  return (
    <StatusMessage>
      {settings.a2a ? t('agent.a2aAddress', { address }) : t('agent.a2aOff')}
    </StatusMessage>
  );
}
