import { useState } from 'react';
import { useTranslation } from '@openjcockpit/i18n';
import { Panel, PanelBody, PanelHeader, PanelTitle, StatusMessage } from '@openjcockpit/ui';
import { ChoiceField } from '../form/fields';
import { useOptions } from '../form/options';
import { ExecutionList } from './ExecutionList';

/** The latest runs of all agents. */
export function ExecutionsPage() {
  const { t } = useTranslation('agentRuntime');
  const [agent, setAgent] = useState('');
  const agents = useOptions('agent-bindings', {});
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t('kinds.executions.title')}</PanelTitle>
      </PanelHeader>
      <PanelBody>
        <StatusMessage>{t('kinds.executions.hint')}</StatusMessage>
        <ChoiceField
          label={t('executions.filter')}
          value={agent}
          onChange={setAgent}
          options={agents}
        />
        <ExecutionList agent={agent} />
      </PanelBody>
    </Panel>
  );
}
