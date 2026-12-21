import { Link } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import {
  ActionRow,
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
import type { DefinitionKind } from '../sections';
import type { DefinitionSummary } from '../types';
import { useRuntimePaths, useRuntimeQuery, useWriteAccess } from '../useRuntime';

/** The files of one kind. */
export function DefinitionsPage({ kind }: { kind: DefinitionKind }) {
  const { t } = useTranslation('agentRuntime');
  const definitions = useRuntimeQuery<DefinitionSummary[]>(`definitions/${kind}`);
  const paths = useRuntimePaths();
  const canWrite = useWriteAccess();
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t(`kinds.${kind}.title`)}</PanelTitle>
        {canWrite && (
          <ActionRow>
            {kind === 'agents' && (
              <Link
                className={buttonClass({ variant: 'primary' })}
                to={paths.create('agent-bindings')}
              >
                {t('kinds.agent-bindings.add')}
              </Link>
            )}
            <Link className={buttonClass({ variant: 'secondary' })} to={paths.create(kind)}>
              {t(`kinds.${kind}.add`)}
            </Link>
          </ActionRow>
        )}
      </PanelHeader>
      <PanelBody>
        <StatusMessage>{t(`kinds.${kind}.hint`)}</StatusMessage>
        <RuntimeQuery
          query={definitions}
          loadFailed={t('list.loadFailed')}
          isEmpty={(files) => files.length === 0}
          empty={<EmptyState title={t('list.empty')} hint={t('list.emptyHint', { kind })} />}
        >
          {(files) =>
            files.map((file) => (
              <ListRow key={file.id}>
                <div>
                  <Link to={paths.detail(kind, file.id)}>{file.name ?? file.id}</Link>
                  <small>{file.problem ?? file.description ?? file.id}</small>
                </div>
                {file.problem && <StatusChip label={t('list.invalid')} kind="error" />}
              </ListRow>
            ))
          }
        </RuntimeQuery>
      </PanelBody>
    </Panel>
  );
}
