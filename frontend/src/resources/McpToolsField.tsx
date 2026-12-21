import { useTranslation } from '@openjcockpit/i18n';
import { StatusMessage } from '@openjcockpit/ui';
import { ChoicesField, FieldGroup } from '../form/fields';
import type { Resource, ToolInventory } from '../types';
import { useRuntimeQuery } from '../useRuntime';

export interface McpBinding {
  serverRef: string;
  allowedTools: string[];
}

interface Props {
  label: string;
  hint?: string;
  value: McpBinding[];
  onChange: (servers: McpBinding[]) => void;
}

/** Which tools of which MCP servers an agent may use. Choosing a tool binds its server. */
export function McpToolsField({ label, hint, value, onChange }: Props) {
  const { t } = useTranslation('agentRuntime');
  const servers = useRuntimeQuery<Resource[]>('resources/mcp-servers').data;
  const inventory = useRuntimeQuery<ToolInventory>('tools').data;
  if (!servers || !inventory) return <StatusMessage>{t('loading')}</StatusMessage>;

  const names = new Map(servers.map(({ id, metadata }) => [id, metadata.displayName ?? id]));
  const ids = [...new Set([...names.keys(), ...value.map((bound) => bound.serverRef)])];
  const change = (serverRef: string, allowedTools: string[]) => {
    const others = value.filter((bound) => bound.serverRef !== serverRef);
    onChange(allowedTools.length ? [...others, { serverRef, allowedTools }] : others);
  };
  return (
    <FieldGroup title={label}>
      <StatusMessage>{ids.length ? hint : t('form.noChoices')}</StatusMessage>
      {ids.map((id) => {
        const problem = inventory.unavailableServers[id];
        return (
          <ChoicesField
            key={id}
            label={names.get(id) ?? id}
            hint={problem && t('tools.unavailable', { reason: problem })}
            value={value.find((bound) => bound.serverRef === id)?.allowedTools ?? []}
            onChange={(tools) => change(id, tools)}
            options={inventory.tools
              .filter((tool) => tool.server === id)
              .map(({ name, description }) => ({
                value: name,
                label: name,
                hint: description ?? undefined,
              }))}
          />
        );
      })}
    </FieldGroup>
  );
}
