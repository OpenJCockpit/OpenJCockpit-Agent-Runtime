/** Markdown files that are edited as they are. Also the URL segment and the API name. */
export const DEFINITION_KINDS = ['agents', 'skills'] as const;
export type DefinitionKind = (typeof DEFINITION_KINDS)[number];

/** Settings that are edited in a form. Also the URL segment and the API name. */
export const RESOURCE_KINDS = [
  'agent-bindings',
  'a2a-agents',
  'llm-providers',
  'model-profiles',
  'mcp-servers',
  'guardrails',
  'policies',
  'secrets',
] as const;
export type ResourceKind = (typeof RESOURCE_KINDS)[number];

export type Kind = DefinitionKind | ResourceKind;

export type Section = Kind | 'tools' | 'approvals' | 'audit' | 'executions' | 'settings';

/** The navigation: the first row shows the groups, the second row the sections of the open group. */
export const GROUPS: {
  id: 'agents' | 'models' | 'tools' | 'governance' | 'operations';
  sections: Section[];
}[] = [
  { id: 'agents', sections: ['agents', 'agent-bindings', 'skills', 'a2a-agents'] },
  { id: 'models', sections: ['llm-providers', 'model-profiles'] },
  { id: 'tools', sections: ['mcp-servers', 'tools'] },
  { id: 'governance', sections: ['guardrails', 'policies', 'approvals', 'audit'] },
  { id: 'operations', sections: ['executions', 'secrets', 'settings'] },
];

const SLUG = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;

/** The runtime's own rule for an id, which becomes a file name. */
export function isSlug(value: string): boolean {
  return value.length <= 64 && SLUG.test(value);
}

/** A valid agent file. The text is quoted as JSON, which is also valid YAML. */
export function agentMarkdown(id: string, name: string, description: string, body: string): string {
  return `---
id: ${id}
name: ${JSON.stringify(name)}
version: "1.0.0"
description: ${JSON.stringify(description)}
model: agent-chat
guardrails:
  - pii-protection
tools: []
---
${body}`;
}

export const AGENT_BODY = `# Role
You are …

# Goals
- …

# Instructions
- …
`;

/** A starting point for a new file; the runtime refuses files it cannot load. */
export function template(kind: DefinitionKind, id: string): string {
  const name = id || 'my-file';
  if (kind === 'agents') return agentMarkdown(name, name, '', AGENT_BODY);
  return `---
name: ${name}
description: "When to use this skill"
---
# Instructions
…
`;
}

/** Cuts a Markdown file into its settings (with the --- lines) and the text below them. */
export function splitMarkdown(content: string): { settings: string; body: string } {
  const settings = /^---\r?\n[\s\S]*?\r?\n---[ \t]*(?:\r?\n|$)/.exec(content)?.[0] ?? '';
  return { settings, body: content.slice(settings.length) };
}
