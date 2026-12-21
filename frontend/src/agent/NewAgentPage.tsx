import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import {
  ActionRow,
  Button,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  SelectField,
  StatusMessage,
  TextAreaField,
  TextField,
} from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import { ChoiceField, LinesField } from '../form/fields';
import { NameField } from '../form/NameField';
import { useOptions } from '../form/options';
import { AGENT_BODY, agentMarkdown, isSlug } from '../sections';
import { useAction } from '../useAction';
import { useRuntimePaths, useRuntimeSend, useWriteAccess } from '../useRuntime';

/** Creates an agent: its instructions (an agent file) and its configuration (a binding), in one form. */
export function NewAgentPage() {
  const { t } = useTranslation('agentRuntime');
  const navigate = useNavigate();
  const paths = useRuntimePaths();
  const { send } = useRuntimeSend();
  const canWrite = useWriteAccess();
  const { run, error, clear, pending } = useAction();
  const profiles = useOptions('model-profiles', {});
  const definitions = useOptions('agents', {}) ?? [];
  const [id, setId] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [description, setDescription] = useState('');
  /** The agent file to use; empty: create one. */
  const [agentRef, setAgentRef] = useState('');
  const [body, setBody] = useState(AGENT_BODY);
  const [modelProfileRef, setModelProfileRef] = useState('');
  const [tenants, setTenants] = useState(['local']);

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    void run(
      async () => {
        if (!agentRef) {
          const content = agentMarkdown(id, displayName, description, body);
          await send('POST', 'definitions/agents', { id, content });
          // If the next step fails, the second attempt uses the file that now exists.
          setAgentRef(id);
        }
        await send('POST', 'resources/agent-bindings', {
          metadata: {
            name: id,
            displayName,
            description,
            version: '1.0.0',
            tenants,
            enabled: true,
          },
          spec: { agentRef: agentRef || id, modelProfileRef },
        });
        await navigate(paths.agentTab(id, 'general'));
      },
      t('editor.created', { id }),
    );
  }

  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t('kinds.agent-bindings.add')}</PanelTitle>
        <Link to={paths.list('agent-bindings')}>{t('editor.backToList')}</Link>
      </PanelHeader>
      <PanelBody as="form" onSubmit={onSubmit}>
        <ActionError error={error} onDismiss={clear} />
        <StatusMessage>{t('agent.newHint')}</StatusMessage>
        <NameField value={id} onChange={setId} />
        <TextField
          label={t('common.displayName')}
          required
          value={displayName}
          onChange={setDisplayName}
        />
        <TextField
          label={t('common.description')}
          hint={t('agent.descriptionHint')}
          required
          value={description}
          onChange={setDescription}
        />
        <SelectField
          label={t('fields.agentRef.label')}
          hint={t('agent.definitionHint')}
          value={agentRef}
          onChange={setAgentRef}
          options={[{ value: '', label: t('agent.newDefinition') }, ...definitions]}
        />
        {!agentRef && (
          <TextAreaField
            label={t('agent.instructions')}
            hint={t('agent.instructionsHint')}
            required
            rows={12}
            value={body}
            onChange={setBody}
          />
        )}
        <ChoiceField
          label={t('fields.modelProfileRef.label')}
          hint={t('fields.modelProfileRef.hint')}
          required
          value={modelProfileRef}
          onChange={setModelProfileRef}
          options={profiles}
        />
        {profiles?.length === 0 && (
          <StatusMessage>
            {t('agent.noProfiles')}{' '}
            <Link to={paths.create('model-profiles')}>{t('kinds.model-profiles.add')}</Link>
          </StatusMessage>
        )}
        <LinesField
          label={t('common.tenants')}
          hint={t('agent.tenantsHint')}
          required
          value={tenants}
          onChange={setTenants}
        />
        <ActionRow>
          <Button
            variant="primary"
            type="submit"
            disabled={!canWrite || !isSlug(id) || !modelProfileRef || pending}
          >
            {t('resource.create')}
          </Button>
        </ActionRow>
      </PanelBody>
    </Panel>
  );
}
