import { useState } from 'react';
import { useTranslation } from '@openjcockpit/i18n';
import {
  ActionRow,
  Button,
  EmptyState,
  ListRow,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusMessage,
} from '@openjcockpit/ui';
import { ActionError } from '../ActionError';
import type { A2aCheck, McpCheck, ProviderCheck } from '../types';
import { useAction } from '../useAction';
import { useAdmin, useRuntimeSend } from '../useRuntime';

/** Kinds that point at something elsewhere that can be tried. */
export type CheckedKind = 'llm-providers' | 'mcp-servers' | 'a2a-agents';

export const isChecked = (kind: string): kind is CheckedKind =>
  ['llm-providers', 'mcp-servers', 'a2a-agents'].includes(kind);

type Found = { id: string; name: string; description?: string | null };

/** What the other side offers, from each kind's own answer. */
function found(kind: CheckedKind, result: unknown): { error: string | null; items: Found[] } {
  if (kind === 'llm-providers') {
    const { error, models } = result as ProviderCheck;
    return { error, items: models.map((model) => ({ id: model, name: model })) };
  }
  if (kind === 'mcp-servers') {
    const { error, tools } = result as McpCheck;
    return { error, items: tools.map((tool) => ({ id: tool.name, ...tool })) };
  }
  const { error, card } = result as A2aCheck;
  if (!card) return { error, items: [] };
  const { url, name, version, description, skills = [] } = card;
  return {
    error,
    items: [
      { id: url, name: [name, version].filter(Boolean).join(' '), description: description ?? url },
      ...skills,
    ],
  };
}

/** Connects with the saved settings and shows what is found. */
export function ConnectionCheck({
  kind,
  id,
  dirty,
}: {
  kind: CheckedKind;
  id: string;
  dirty: boolean;
}) {
  const { t } = useTranslation('agentRuntime');
  const { send } = useRuntimeSend();
  const admin = useAdmin();
  const { run, error, clear, pending } = useAction();
  const [result, setResult] = useState<ReturnType<typeof found> | null>(null);
  if (!admin) return null;

  const check = () =>
    run(async () => {
      setResult(null);
      setResult(found(kind, await send('POST', `resources/${kind}/${id}/check`)));
    });
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t(`check.${kind}.title`)}</PanelTitle>
      </PanelHeader>
      <PanelBody>
        <ActionError error={error} onDismiss={clear} />
        <StatusMessage>{dirty ? t('check.saveFirst') : t(`check.${kind}.hint`)}</StatusMessage>
        <ActionRow>
          <Button variant="secondary" disabled={pending || dirty} onClick={() => void check()}>
            {pending ? t('check.busy') : t(`check.${kind}.action`)}
          </Button>
        </ActionRow>
        <div role="status">
          {result?.error && (
            <StatusMessage variant="error">
              {t('check.failed', { reason: result.error })}
            </StatusMessage>
          )}
          {result && !result.error && (
            <>
              <StatusMessage>{t('check.ok')}</StatusMessage>
              {result.items.length === 0 && <EmptyState title={t('check.nothing')} />}
              {result.items.map((item) => (
                <ListRow key={item.id}>
                  <div>
                    {item.name}
                    <small>{item.description}</small>
                  </div>
                </ListRow>
              ))}
            </>
          )}
        </div>
      </PanelBody>
    </Panel>
  );
}
