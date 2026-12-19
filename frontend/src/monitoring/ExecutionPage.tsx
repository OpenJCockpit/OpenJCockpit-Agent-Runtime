import { Link, useParams } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import { Panel, PanelHeader, PanelTitle } from '@openjcockpit/ui';
import { useRuntimePaths } from '../useRuntime';
import { ExecutionView } from './ExecutionView';

/** One run. */
export function ExecutionPage() {
  const { executionId = '' } = useParams();
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t('executions.one')}</PanelTitle>
        <Link to={paths.list('executions')}>{t('editor.backToList')}</Link>
      </PanelHeader>
      <ExecutionView id={executionId} />
    </Panel>
  );
}
