import type en from '../locales/en.json';
import type { Source } from '../form/options';
import type { ResourceKind } from '../sections';
import type { Spec } from '../types';

type Texts = (typeof en)['agentRuntime'];
export type OptionKey = keyof Texts['options'];

export const CAPABILITIES = [
  'TOOLS',
  'STRUCTURED_OUTPUT',
  'VISION',
  'REASONING',
  'LONG_CONTEXT',
] as const satisfies OptionKey[];

/** One setting of a resource. `path` is where it is in the spec; its texts are `fields.<name>`. */
export type Field = {
  name: keyof Texts['fields'];
  path: string;
  required?: boolean;
  /** Only shown, and only saved, when this holds. */
  when?: (spec: Spec) => boolean;
} & (
  | { type: 'text'; suggestions?: Source }
  | { type: 'number'; min?: number; max?: number; step?: 'any' }
  | { type: 'lines' | 'pairs' | 'checkbox' | 'rules' | 'mcpTools' }
  | { type: 'choice' | 'choices'; options: readonly OptionKey[] | Source }
);

const credential: Field = {
  name: 'credentialRef',
  path: 'credentialRef',
  type: 'choice',
  options: 'secrets',
};
const headers: Field = { name: 'headers', path: 'headers', type: 'pairs' };

export const RESOURCE_FIELDS: Record<Exclude<ResourceKind, 'agent-bindings'>, Field[]> = {
  secrets: [
    {
      name: 'source',
      path: 'source',
      type: 'choice',
      required: true,
      options: ['STORED', 'ENV', 'FILE'],
    },
    {
      name: 'envName',
      path: 'key',
      type: 'text',
      required: true,
      suggestions: 'secretEnvNames',
      when: (spec) => spec.source === 'ENV',
    },
    {
      name: 'fileName',
      path: 'key',
      type: 'text',
      required: true,
      when: (spec) => spec.source === 'FILE',
    },
  ],
  'llm-providers': [
    {
      name: 'providerType',
      path: 'type',
      type: 'choice',
      required: true,
      options: ['OPENAI', 'ANTHROPIC', 'AZURE_OPENAI', 'GEMINI', 'OLLAMA', 'OPENAI_COMPATIBLE'],
    },
    { name: 'baseUrl', path: 'baseUrl', type: 'text' },
    credential,
    {
      name: 'apiVersion',
      path: 'apiVersion',
      type: 'text',
      when: (spec) => spec.type === 'AZURE_OPENAI',
    },
    headers,
    { name: 'connectTimeoutSeconds', path: 'connectTimeoutSeconds', type: 'number', min: 1 },
    { name: 'requestTimeoutSeconds', path: 'requestTimeoutSeconds', type: 'number', min: 1 },
    { name: 'maxRetries', path: 'maxRetries', type: 'number', min: 0, max: 10 },
    {
      name: 'proxyUrl',
      path: 'proxyUrl',
      type: 'text',
      when: (spec) => spec.type !== 'GEMINI' && spec.type !== 'OLLAMA',
    },
  ],
  'model-profiles': [
    {
      name: 'providerRef',
      path: 'providerRef',
      type: 'choice',
      options: 'llm-providers',
      when: (spec) => !spec.role,
    },
    {
      name: 'model',
      path: 'model',
      type: 'text',
      suggestions: 'models',
      when: (spec) => !spec.role,
    },
    {
      name: 'role',
      path: 'role',
      type: 'choice',
      options: 'modelRoles',
      when: (spec) => !spec.providerRef,
    },
    { name: 'temperature', path: 'temperature', type: 'number', min: 0, max: 2, step: 'any' },
    { name: 'topP', path: 'topP', type: 'number', min: 0, max: 1, step: 'any' },
    { name: 'maxTokens', path: 'maxTokens', type: 'number', min: 1 },
    { name: 'capabilities', path: 'capabilities', type: 'choices', options: CAPABILITIES },
    { name: 'fallbacks', path: 'fallbacks', type: 'choices', options: 'model-profiles' },
  ],
  'mcp-servers': [
    {
      name: 'transport',
      path: 'transport',
      type: 'choice',
      required: true,
      options: ['STREAMABLE_HTTP', 'SSE'],
    },
    { name: 'url', path: 'url', type: 'text', required: true },
    credential,
    {
      name: 'credentialHeader',
      path: 'credentialHeader',
      type: 'text',
      when: (spec) => Boolean(spec.credentialRef),
    },
    headers,
    { name: 'timeoutSeconds', path: 'timeoutSeconds', type: 'number', min: 1 },
  ],
  guardrails: [
    {
      name: 'guardrailType',
      path: 'type',
      type: 'choice',
      required: true,
      options: ['PII', 'SECRET_LEAKAGE', 'DENY_PATTERNS', 'MAX_LENGTH', 'JSON_OUTPUT'],
    },
    {
      name: 'stages',
      path: 'stages',
      type: 'choices',
      options: ['INPUT', 'OUTPUT', 'TOOL_INPUT', 'TOOL_OUTPUT'],
    },
    {
      name: 'patterns',
      path: 'patterns',
      type: 'lines',
      when: (spec) => spec.type === 'DENY_PATTERNS',
    },
    {
      name: 'maxLength',
      path: 'maxLength',
      type: 'number',
      min: 1,
      required: true,
      when: (spec) => spec.type === 'MAX_LENGTH',
    },
    {
      name: 'requiredFields',
      path: 'requiredFields',
      type: 'lines',
      when: (spec) => spec.type === 'JSON_OUTPUT',
    },
  ],
  policies: [
    { name: 'mandatory', path: 'mandatory', type: 'checkbox' },
    { name: 'rules', path: 'rules', type: 'rules' },
    { name: 'approvalTimeoutSeconds', path: 'approvalTimeoutSeconds', type: 'number', min: 1 },
  ],
  'a2a-agents': [{ name: 'cardUrl', path: 'cardUrl', type: 'text', required: true }, credential],
};

/** The settings of an agent binding, by tab of the agent's page. */
export const AGENT_FIELDS = {
  general: [
    { name: 'agentRef', path: 'agentRef', type: 'choice', required: true, options: 'agents' },
    { name: 'agentVersion', path: 'agentVersion', type: 'text' },
  ],
  model: [
    {
      name: 'modelProfileRef',
      path: 'modelProfileRef',
      type: 'choice',
      required: true,
      options: 'model-profiles',
    },
    {
      name: 'requiredCapabilities',
      path: 'requiredCapabilities',
      type: 'choices',
      options: CAPABILITIES,
    },
  ],
  skills: [{ name: 'skills', path: 'skills', type: 'choices', options: 'skills' }],
  'mcp-servers': [{ name: 'mcpServers', path: 'mcpServers', type: 'mcpTools' }],
  tools: [{ name: 'tools', path: 'tools', type: 'choices', options: 'runtimeTools' }],
  guardrails: [{ name: 'guardrails', path: 'guardrails', type: 'choices', options: 'guardrails' }],
  policies: [{ name: 'policies', path: 'policies', type: 'choices', options: 'policies' }],
  execution: [
    {
      name: 'runTimeoutSeconds',
      path: 'execution.timeoutSeconds',
      type: 'number',
      min: 1,
      max: 3000,
    },
    { name: 'maxToolCalls', path: 'execution.maxToolCalls', type: 'number', min: 1 },
    { name: 'maxIterations', path: 'execution.maxIterations', type: 'number', min: 1, max: 20 },
  ],
  a2a: [{ name: 'a2aEnabled', path: 'a2a.enabled', type: 'checkbox' }],
} satisfies Record<string, Field[]>;

/** Kinds that are stored as Markdown, with room for notes. */
export const WITH_NOTES: ResourceKind[] = ['mcp-servers', 'guardrails', 'policies'];

/** A sensible start for something new. */
export const NEW_SPEC: Record<Exclude<ResourceKind, 'agent-bindings'>, Spec> = {
  secrets: { source: 'STORED' },
  'llm-providers': { type: 'OPENAI' },
  'model-profiles': {},
  'mcp-servers': { transport: 'STREAMABLE_HTTP' },
  guardrails: { type: 'PII', stages: ['INPUT', 'OUTPUT'] },
  policies: { mandatory: false, rules: [{ tools: ['*'], effect: 'REQUIRE_APPROVAL' }] },
  'a2a-agents': {},
};

/** Reads `a` or `a.b`. */
export function valueAt(spec: Spec, path: string): unknown {
  const [first, second] = path.split('.') as [string, string?];
  return second ? (spec[first] as Spec | undefined)?.[second] : spec[first];
}

/** A copy with `a` or `a.b` changed; an empty text removes it. */
export function withValue(spec: Spec, path: string, value: unknown): Spec {
  const [first, second] = path.split('.') as [string, string?];
  const set = value === '' ? undefined : value;
  return {
    ...spec,
    [first]: second ? { ...(spec[first] as Spec | undefined), [second]: set } : set,
  };
}

/** The spec without settings that do not apply, such as those of another type. */
export function applicable(fields: Field[], spec: Spec): Spec {
  const shown = new Set(
    fields.filter((field) => field.when?.(spec) !== false).map(({ path }) => path),
  );
  const hidden = fields.map(({ path }) => path).filter((path) => !shown.has(path));
  return hidden.reduce((rest, path) => withValue(rest, path, undefined), spec);
}
