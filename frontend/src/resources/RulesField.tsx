import { useState } from 'react';
import { useTranslation } from '@openjcockpit/i18n';
import { ActionRow, Button, SelectField, StatusMessage, TextField } from '@openjcockpit/ui';
import { FieldGroup, LinesField } from '../form/fields';

export interface Rule {
  tools: string[];
  effect: string;
  reason?: string | null;
}

interface Props {
  label: string;
  hint?: string;
  value: Rule[];
  onChange: (rules: Rule[]) => void;
}

/** The rules of a policy. */
export function RulesField({ label, hint, value, onChange }: Props) {
  const { t } = useTranslation('agentRuntime');
  // The ids keep each rule's typed text with it when another rule is removed.
  const [rows, setRows] = useState(() => value.map((rule, id) => ({ id, rule })));
  const update = (next: typeof rows) => {
    setRows(next);
    onChange(next.map((row) => row.rule));
  };
  const change = (id: number, part: Partial<Rule>) =>
    update(rows.map((row) => (row.id === id ? { id, rule: { ...row.rule, ...part } } : row)));
  const nextId = Math.max(-1, ...rows.map((row) => row.id)) + 1;

  return (
    <FieldGroup title={label}>
      <StatusMessage>{hint}</StatusMessage>
      {rows.map(({ id, rule }, index) => (
        <FieldGroup key={id} title={t('rules.rule', { number: index + 1 })}>
          <LinesField
            label={t('rules.tools')}
            hint={t('rules.toolsHint')}
            required
            value={rule.tools}
            onChange={(tools) => change(id, { tools })}
          />
          <SelectField
            label={t('rules.effect')}
            value={rule.effect}
            onChange={(effect) => change(id, { effect })}
            options={(['ALLOW', 'REQUIRE_APPROVAL', 'DENY'] as const).map((effect) => ({
              value: effect,
              label: t(`options.${effect}`),
            }))}
          />
          <TextField
            label={t('rules.reason')}
            maxLength={512}
            value={rule.reason ?? ''}
            onChange={(reason) => change(id, { reason })}
          />
          <ActionRow>
            <Button
              type="button"
              variant="secondary"
              onClick={() => update(rows.filter((row) => row.id !== id))}
            >
              {t('rules.remove', { number: index + 1 })}
            </Button>
          </ActionRow>
        </FieldGroup>
      ))}
      <ActionRow>
        <Button
          type="button"
          variant="secondary"
          onClick={() => update([...rows, { id: nextId, rule: { tools: [], effect: 'ALLOW' } }])}
        >
          {t('rules.add')}
        </Button>
      </ActionRow>
    </FieldGroup>
  );
}
