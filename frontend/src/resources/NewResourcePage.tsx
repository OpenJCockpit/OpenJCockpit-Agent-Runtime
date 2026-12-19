import type { FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import { ActionRow, Button, Panel, PanelBody, PanelHeader, PanelTitle } from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { NameField } from '../form/NameField';
import { isSlug } from '../sections';
import { useAction } from '../useAction';
import { useRuntimePaths, useRuntimeSend, useWriteAccess } from '../useRuntime';
import { applicable, NEW_SPEC, RESOURCE_FIELDS } from './resourceFields';
import { ResourceForm } from './ResourceForm';
import type { FormKind } from './ResourcePage';
import { useResourceDraft } from './useResourceDraft';

/** Creates a resource. */
export function NewResourcePage({ kind }: { kind: FormKind }) {
  const { t } = useTranslation('agentRuntime');
  const navigate = useNavigate();
  const paths = useRuntimePaths();
  const { send } = useRuntimeSend();
  const canWrite = useWriteAccess();
  const { run, error, clear, pending } = useAction();
  const fields = RESOURCE_FIELDS[kind];
  const draft = useResourceDraft({
    kind,
    id: '',
    metadata: { name: '', version: '1.0.0', labels: {}, tenants: [], enabled: true },
    spec: NEW_SPEC[kind],
    notes: null,
    revision: null,
    updatedAt: null,
    problem: null,
  });
  const { name } = draft.value.metadata;

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    void run(
      async () => {
        const { spec, ...change } = draft.value;
        await send('POST', `resources/${kind}`, { ...change, spec: applicable(fields, spec) });
        await navigate(paths.detail(kind, name));
      },
      t('editor.created', { id: name }),
    );
  }

  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t(`kinds.${kind}.add`)}</PanelTitle>
        <Link to={paths.list(kind)}>{t('editor.backToList')}</Link>
      </PanelHeader>
      <PanelBody as="form" onSubmit={onSubmit}>
        <ActionError error={error} onDismiss={clear} />
        <NameField value={name} onChange={(next) => draft.changeMetadata({ name: next })} />
        <ResourceForm kind={kind} fields={fields} draft={draft} hasValue={null} />
        <ActionRow>
          <Button variant="primary" type="submit" disabled={!canWrite || !isSlug(name) || pending}>
            {t('resource.create')}
          </Button>
        </ActionRow>
      </PanelBody>
    </Panel>
  );
}
