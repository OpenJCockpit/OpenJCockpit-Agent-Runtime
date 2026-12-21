import { useId, useState, type ReactNode } from 'react';
import { useTranslation } from '@openjcockpit/i18n';
import {
  CheckboxField,
  SelectField,
  StatusMessage,
  TextAreaField,
  TextField,
} from '@openjcockpit/ui';
import styles from './Form.module.scss';
import type { Option } from './options';

/*
 * Number and list fields keep the text as typed and report what it means: turning the value back into text on every key
 * would eat half-typed input. A form that loads other values must therefore give them a new `key`.
 */

interface FieldProps<T> {
  label: string;
  hint?: string;
  required?: boolean;
  value: T;
  onChange: (value: T) => void;
}

interface NumberFieldProps extends FieldProps<number | undefined> {
  min?: number;
  max?: number;
  step?: number | 'any';
}

export function NumberField({ value, onChange, ...props }: NumberFieldProps) {
  const [text, setText] = useState(value?.toString() ?? '');
  return (
    <TextField
      {...props}
      type="number"
      value={text}
      onChange={(next) => {
        setText(next);
        onChange(next === '' ? undefined : Number(next));
      }}
    />
  );
}

/** One value per line. */
export function LinesField({ value, onChange, ...props }: FieldProps<string[]>) {
  const [text, setText] = useState(value.join('\n'));
  return (
    <TextAreaField
      {...props}
      rows={3}
      spellCheck={false}
      className={styles.code}
      value={text}
      onChange={(next) => {
        setText(next);
        onChange([...new Set(next.split('\n').map((line) => line.trim()))].filter(Boolean));
      }}
    />
  );
}

/** One `name: value` per line. */
export function PairsField({ value, onChange, ...props }: FieldProps<Record<string, string>>) {
  return (
    <LinesField
      {...props}
      value={Object.entries(value).map(([name, text]) => `${name}: ${text}`)}
      onChange={(lines) =>
        onChange(
          Object.fromEntries(
            lines.map((line) => {
              const [name, ...rest] = line.split(':');
              return [name!.trim(), rest.join(':').trim()];
            }),
          ),
        )
      }
    />
  );
}

/** A text field with suggestions; any text is allowed. */
export function SuggestField({
  value,
  onChange,
  options,
  ...props
}: FieldProps<string> & { options: Option[] | undefined }) {
  const list = useId();
  return (
    <>
      <TextField {...props} autoComplete="off" list={list} value={value} onChange={onChange} />
      <datalist id={list}>
        {options?.map((option) => (
          <option key={option.value} value={option.value} />
        ))}
      </datalist>
    </>
  );
}

/** One choice, or none. A value that is no longer offered stays visible. */
export function ChoiceField({
  value,
  onChange,
  options = [],
  ...props
}: FieldProps<string> & { options: Option[] | undefined }) {
  const { t } = useTranslation('agentRuntime');
  const unknown = value && !options.some((option) => option.value === value);
  return (
    <SelectField
      {...props}
      value={value}
      onChange={onChange}
      options={[
        { value: '', label: t('form.choose') },
        ...(unknown ? [{ value, label: value }] : []),
        ...options,
      ]}
    />
  );
}

export function FieldGroup({ title, children }: { title: string; children: ReactNode }) {
  return (
    <fieldset className={styles.group}>
      <legend>{title}</legend>
      {children}
    </fieldset>
  );
}

/** Any number of choices. A chosen value that is no longer offered stays visible, so that it can be removed. */
export function ChoicesField({
  label,
  hint,
  value,
  onChange,
  options,
}: FieldProps<string[]> & { options: Option[] | undefined }) {
  const { t } = useTranslation('agentRuntime');
  const missing: Option[] = options
    ? value
        .filter((chosen) => !options.some((option) => option.value === chosen))
        .map((chosen) => ({ value: chosen, label: chosen, hint: t('form.missing') }))
    : [];
  const all = [...missing, ...(options ?? [])];
  return (
    <FieldGroup title={label}>
      {hint && <StatusMessage>{hint}</StatusMessage>}
      {options && all.length === 0 && <StatusMessage>{t('form.noChoices')}</StatusMessage>}
      {all.map((option) => (
        <CheckboxField
          key={option.value}
          label={option.label}
          hint={option.hint}
          checked={value.includes(option.value)}
          onChange={(checked) =>
            onChange(
              checked
                ? [...value, option.value]
                : value.filter((chosen) => chosen !== option.value),
            )
          }
        />
      ))}
    </FieldGroup>
  );
}
