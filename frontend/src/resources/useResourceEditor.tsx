import type { FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import { ActionRow, Button, StatusMessage, useConfirmDialog } from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import type { ResourceView } from '../types';
import { useAction } from '../useAction';
import { useRuntimePaths, useRuntimeSend, useWriteAccess } from '../useRuntime';
import { applicable, type Field } from './resourceFields';
import { useResourceDraft } from './useResourceDraft';

/** Editing, saving and deleting one resource. */
export function useResourceEditor({ resource, usedBy }: ResourceView, fields: Field[]) {
  const { t } = useTranslation('agentRuntime');
  const navigate = useNavigate();
  const paths = useRuntimePaths();
  const { send, remove } = useRuntimeSend();
  const canWrite = useWriteAccess();
  const action = useAction();
  const { confirm, dialog } = useConfirmDialog();
  const draft = useResourceDraft(resource);
  const { kind, id } = resource;
  const path = `resources/${kind}/${id}`;

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!draft.dirty || draft.conflict) return;
    void action.run(
      async () => {
        const { spec, ...change } = draft.value;
        await send('PUT', path, { ...change, spec: applicable(fields, spec) });
        draft.reset();
      },
      t('editor.saved', { id }),
    );
  }

  const askDelete = () =>
    confirm({
      title: t('resource.deleteTitle'),
      message: t('resource.deleteMessage', { id }),
      confirmLabel: t('editor.delete'),
      cancelLabel: t('editor.cancel'),
      busyLabel: t('editor.deleting'),
      onConfirm: () =>
        action.run(
          async () => {
            await remove(path, resource.revision);
            await navigate(paths.list(kind));
          },
          t('editor.deleted', { id }),
        ),
    });

  const notices = (
    <>
      <ActionError error={action.error} onDismiss={action.clear} />
      {resource.problem && (
        <StatusMessage variant="error">
          {t('errors.RESOURCE_INVALID', { reason: resource.problem })}
        </StatusMessage>
      )}
      {draft.conflict && (
        <>
          <StatusMessage variant="error">{t('editor.changedElsewhere')}</StatusMessage>
          <ActionRow>
            <Button variant="secondary" type="button" onClick={draft.reset}>
              {t('editor.discard')}
            </Button>
          </ActionRow>
        </>
      )}
    </>
  );

  const buttons = canWrite && (
    <ActionRow>
      <Button
        variant="primary"
        type="submit"
        disabled={!draft.dirty || draft.conflict || action.pending}
      >
        {t('editor.save')}
      </Button>
      <Button
        variant="secondary"
        type="button"
        disabled={!draft.dirty || action.pending}
        onClick={draft.reset}
      >
        {t('editor.undo')}
      </Button>
      <Button
        variant="danger"
        type="button"
        disabled={usedBy.length > 0 || action.pending}
        onClick={askDelete}
      >
        {t('editor.delete')}
      </Button>
      {dialog}
    </ActionRow>
  );

  return { draft, canWrite, onSubmit, notices, buttons };
}
