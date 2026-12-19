import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import { ActionRow, Button, PanelBody, StatusMessage, TextAreaField } from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { RuntimeQuery } from '../RuntimeQuery';
import { splitMarkdown } from '../sections';
import type { Definition } from '../types';
import { useAction } from '../useAction';
import { useRuntimePaths, useRuntimeQuery, useRuntimeSend, useWriteAccess } from '../useRuntime';

/** The text of the agent file. Its settings are kept as they are. */
export function InstructionsTab({ agentRef }: { agentRef: string }) {
  const { t } = useTranslation('agentRuntime');
  const file = useRuntimeQuery<Definition>(`definitions/agents/${agentRef}`);
  return (
    <RuntimeQuery query={file} loadFailed={t('editor.loadFailed')}>
      {(loaded) => <InstructionsForm file={loaded} />}
    </RuntimeQuery>
  );
}

function InstructionsForm({ file }: { file: Definition }) {
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  const { send } = useRuntimeSend();
  const canWrite = useWriteAccess();
  const { run, error, clear, pending } = useAction();
  const { settings, body } = splitMarkdown(file.content ?? '');
  const [draft, setDraft] = useState<{ body: string; revision: string | null } | null>(null);

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!draft) return;
    void run(
      async () => {
        const content = settings + draft.body;
        await send('PUT', `definitions/agents/${file.id}`, { content, revision: draft.revision });
        setDraft(null);
      },
      t('editor.saved', { id: file.id }),
    );
  }

  return (
    <PanelBody as="form" onSubmit={onSubmit}>
      <ActionError error={error} onDismiss={clear} />
      {file.problem && (
        <StatusMessage variant="error">
          {t('errors.DEFINITION_INVALID', { reason: file.problem })}
        </StatusMessage>
      )}
      <StatusMessage>
        {t('agent.instructionsShared', { id: file.id })}{' '}
        <Link to={paths.detail('agents', file.id)}>{t('agent.openFile')}</Link>
      </StatusMessage>
      <TextAreaField
        label={t('agent.instructions')}
        hint={t('agent.instructionsHint')}
        required
        rows={22}
        readOnly={!canWrite}
        value={draft?.body ?? body}
        onChange={(next) =>
          setDraft((current) => ({ body: next, revision: (current ?? file).revision }))
        }
      />
      {canWrite && (
        <ActionRow>
          <Button variant="primary" type="submit" disabled={!draft || pending}>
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
        </ActionRow>
      )}
    </PanelBody>
  );
}
