import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import {
  ActionRow,
  Button,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusMessage,
  useConfirmDialog,
} from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { RuntimeQuery } from '../RuntimeQuery';
import type { DefinitionKind } from '../sections';
import type { Definition } from '../types';
import { useAction } from '../useAction';
import { useRuntimePaths, useRuntimeQuery, useRuntimeSend, useWriteAccess } from '../useRuntime';
import { MarkdownField } from './MarkdownField';

/** Unsaved text, with the revision it was based on: a reload in the background must not hide a conflict. */
interface Draft {
  content: string;
  revision: string | null;
}

/** One file: view it, and as an admin change or delete it on the runtime's disk. */
export function DefinitionPage({ kind }: { kind: DefinitionKind }) {
  const { definitionId = '' } = useParams();
  const { t } = useTranslation('agentRuntime');
  const file = useRuntimeQuery<Definition>(`definitions/${kind}/${definitionId}`);
  const paths = useRuntimePaths();
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{file.data?.name ?? definitionId}</PanelTitle>
        <Link to={paths.list(kind)}>{t('editor.backToList')}</Link>
      </PanelHeader>
      <RuntimeQuery query={file} loadFailed={t('editor.loadFailed')}>
        {(loaded) => <DefinitionEditor key={definitionId} kind={kind} file={loaded} />}
      </RuntimeQuery>
    </Panel>
  );
}

interface EditorProps {
  kind: DefinitionKind;
  file: Definition;
}

function DefinitionEditor({ kind, file }: EditorProps) {
  const { t } = useTranslation('agentRuntime');
  const navigate = useNavigate();
  const paths = useRuntimePaths();
  const canWrite = useWriteAccess();
  const { send, remove } = useRuntimeSend();
  const { run, error, clear, pending } = useAction();
  const { confirm, dialog } = useConfirmDialog();
  const [draft, setDraft] = useState<Draft | null>(null);
  const content = draft?.content ?? file.content ?? '';
  const changedElsewhere = draft !== null && draft.revision !== file.revision;

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!draft) return;
    void run(
      async () => {
        await send('PUT', `definitions/${kind}/${file.id}`, draft);
        setDraft(null);
      },
      t('editor.saved', { id: file.id }),
    );
  }

  const askDelete = () =>
    confirm({
      title: t('editor.deleteTitle'),
      message: t('editor.deleteMessage', { id: file.id }),
      details: file.files.length
        ? t('editor.deleteFiles', { files: file.files.join(', ') })
        : undefined,
      confirmLabel: t('editor.delete'),
      cancelLabel: t('editor.cancel'),
      busyLabel: t('editor.deleting'),
      onConfirm: () =>
        run(
          async () => {
            await remove(`definitions/${kind}/${file.id}`, file.revision);
            await navigate(paths.list(kind));
          },
          t('editor.deleted', { id: file.id }),
        ),
    });

  return (
    <PanelBody as="form" onSubmit={onSubmit}>
      <ActionError error={error} onDismiss={clear} />
      {file.problem && (
        <StatusMessage variant="error">
          {t('errors.DEFINITION_INVALID', { reason: file.problem })}
        </StatusMessage>
      )}
      {changedElsewhere && (
        <>
          <StatusMessage variant="error">{t('editor.changedElsewhere')}</StatusMessage>
          <ActionRow>
            <Button variant="secondary" type="button" onClick={() => setDraft(null)}>
              {t('editor.discard')}
            </Button>
          </ActionRow>
        </>
      )}
      {file.files.length > 0 && (
        <StatusMessage>{t('editor.otherFiles', { files: file.files.join(', ') })}</StatusMessage>
      )}
      <MarkdownField
        value={content}
        readOnly={!canWrite}
        onChange={(next) =>
          setDraft((current) => ({
            content: next,
            revision: current ? current.revision : file.revision,
          }))
        }
      />
      {canWrite && (
        <ActionRow>
          <Button variant="primary" type="submit" disabled={!draft || changedElsewhere || pending}>
            {t('editor.save')}
          </Button>
          <Button
            variant="secondary"
            type="button"
            disabled={!draft || pending}
            onClick={() => setDraft(null)}
          >
            {t('editor.undo')}
          </Button>
          <Button variant="danger" type="button" disabled={pending} onClick={askDelete}>
            {t('editor.delete')}
          </Button>
        </ActionRow>
      )}
      {dialog}
    </PanelBody>
  );
}
