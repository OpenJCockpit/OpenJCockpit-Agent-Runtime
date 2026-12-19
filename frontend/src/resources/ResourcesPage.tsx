import { Link } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import {
  EmptyState,
  ListRow,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusChip,
  StatusMessage,
  buttonClass,
} from '@openjcockpit/ui';
import { RuntimeQuery } from '../RuntimeQuery';
import type { ResourceKind } from '../sections';
import type { Resource } from '../types';
import { useRuntimePaths, useRuntimeQuery, useWriteAccess } from '../useRuntime';
import { ActiveChip, HealthChip } from './chips';

/** The resources of one kind. */
export function ResourcesPage({ kind }: { kind: ResourceKind }) {
  const { t } = useTranslation('agentRuntime');
  const resources = useRuntimeQuery<Resource[]>(`resources/${kind}`);
  const paths = useRuntimePaths();
  const canWrite = useWriteAccess();
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t(`kinds.${kind}.title`)}</PanelTitle>
        {canWrite && (
          <Link className={buttonClass({ variant: 'primary' })} to={paths.create(kind)}>
            {t(`kinds.${kind}.add`)}
          </Link>
        )}
      </PanelHeader>
      <PanelBody>
        <StatusMessage>{t(`kinds.${kind}.hint`)}</StatusMessage>
        <RuntimeQuery
          query={resources}
          loadFailed={t('resource.listFailed')}
          isEmpty={(list) => list.length === 0}
          empty={<EmptyState title={t('resource.empty')} />}
        >
          {(list) => list.map((resource) => <ResourceRow key={resource.id} resource={resource} />)}
        </RuntimeQuery>
      </PanelBody>
    </Panel>
  );
}

function ResourceRow({ resource: { kind, id, metadata, problem } }: { resource: Resource }) {
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  return (
    <ListRow>
      <div>
        <Link to={paths.detail(kind, id)}>{metadata.displayName ?? id}</Link>
        <small>{problem ?? metadata.description ?? id}</small>
      </div>
      {problem && <StatusChip label={t('list.invalid')} kind="error" />}
      {!metadata.enabled && <StatusChip label={t('form.disabled')} kind="neutral" />}
      {kind === 'agent-bindings' && <ActiveChip id={id} />}
      {kind === 'llm-providers' && <HealthChip id={id} />}
    </ListRow>
  );
}
