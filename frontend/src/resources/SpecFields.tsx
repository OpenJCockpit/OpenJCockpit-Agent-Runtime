import { useTranslation } from '@openjcockpit/i18n';
import { CheckboxField, TextField } from '@openjcockpit/ui';
import {
  ChoiceField,
  ChoicesField,
  LinesField,
  NumberField,
  PairsField,
  SuggestField,
} from '../form/fields';
import { useOptions, type Option, type Source } from '../form/options';
import type { Spec } from '../types';
import { McpToolsField, type McpBinding } from './McpToolsField';
import { valueAt, type Field, type OptionKey } from './resourceFields';
import { RulesField, type Rule } from './RulesField';

interface Props {
  fields: Field[];
  spec: Spec;
  onChange: (path: string, value: unknown) => void;
}

/** The inputs for a resource's own settings. */
export function SpecFields({ fields, spec, onChange }: Props) {
  return fields
    .filter((field) => field.when?.(spec) !== false)
    .map((field) => (
      <SpecField
        key={field.name}
        field={field}
        spec={spec}
        onChange={(value) => onChange(field.path, value)}
      />
    ));
}

interface SpecFieldProps {
  field: Field;
  spec: Spec;
  onChange: (value: unknown) => void;
}

function SpecField({ field, spec, onChange }: SpecFieldProps) {
  const { t } = useTranslation('agentRuntime');
  const value = valueAt(spec, field.path) ?? undefined;
  const common = {
    label: t(`fields.${field.name}.label`),
    hint: t(`fields.${field.name}.hint`),
    required: field.required,
    onChange,
  };
  switch (field.type) {
    case 'number': {
      const { min, max, step } = field;
      return (
        <NumberField {...common} {...{ min, max, step }} value={value as number | undefined} />
      );
    }
    case 'lines':
      return <LinesField {...common} value={(value as string[] | undefined) ?? []} />;
    case 'pairs':
      return <PairsField {...common} value={(value as Record<string, string> | undefined) ?? {}} />;
    case 'checkbox':
      return <CheckboxField {...common} required={undefined} checked={value === true} />;
    case 'rules':
      return <RulesField {...common} value={(value as Rule[] | undefined) ?? []} />;
    case 'mcpTools':
      return <McpToolsField {...common} value={(value as McpBinding[] | undefined) ?? []} />;
    case 'choice':
    case 'choices':
      return typeof field.options === 'string' ? (
        <LoadedOptions source={field.options} spec={spec}>
          {(options) => (
            <Choice {...{ common, value, options }} several={field.type === 'choices'} />
          )}
        </LoadedOptions>
      ) : (
        <Choice
          {...{ common, value }}
          several={field.type === 'choices'}
          options={field.options.map((option: OptionKey) => ({
            value: option,
            label: t(`options.${option}`),
          }))}
        />
      );
    case 'text': {
      const text = (value as string | undefined) ?? '';
      return field.suggestions ? (
        <LoadedOptions source={field.suggestions} spec={spec}>
          {(options) => <SuggestField {...common} value={text} options={options} />}
        </LoadedOptions>
      ) : (
        <TextField {...common} value={text} autoComplete="off" spellCheck={false} />
      );
    }
  }
}

interface LoadedOptionsProps {
  source: Source;
  spec: Spec;
  children: (options: Option[] | undefined) => React.ReactNode;
}

function LoadedOptions({ source, spec, children }: LoadedOptionsProps) {
  return children(useOptions(source, spec));
}

interface ChoiceProps {
  common: { label: string; hint: string; required?: boolean; onChange: (value: unknown) => void };
  value: unknown;
  several: boolean;
  options: Option[] | undefined;
}

function Choice({ common, value, several, options }: ChoiceProps) {
  return several ? (
    <ChoicesField {...common} value={(value as string[] | undefined) ?? []} options={options} />
  ) : (
    <ChoiceField {...common} value={(value as string | undefined) ?? ''} options={options} />
  );
}
