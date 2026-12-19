import type { DefinitionKind, Kind, ResourceKind } from './sections';

export interface RuntimeInfo {
  id: string;
  name: string;
  /** False when the files are mounted read-only. */
  writable: boolean;
  kinds: { kind: Kind; count: number }[];
}

export interface DefinitionSummary {
  kind: DefinitionKind;
  id: string;
  name: string | null;
  description: string | null;
  /** Hash of the content, sent back with a change so nobody's edit is overwritten unseen. */
  revision: string | null;
  /** Why the file is invalid, or null. */
  problem: string | null;
  /** Other files in a skill's folder. */
  files: string[];
}

export interface Definition extends DefinitionSummary {
  /** Null when the file cannot be read as text. */
  content: string | null;
}

export interface Metadata {
  name: string;
  displayName?: string | null;
  description?: string | null;
  version?: string | null;
  labels: Record<string, string>;
  /** Who may use it. Empty: everyone, except for an agent binding, which then nobody may use. */
  tenants: string[];
  enabled: boolean;
}

/** The settings of one kind; `resourceFields.ts` describes what is in it. */
export type Spec = Record<string, unknown>;

export interface Resource {
  kind: ResourceKind;
  id: string;
  metadata: Metadata;
  spec: Spec | null;
  notes: string | null;
  revision: string | null;
  updatedAt: string | null;
  problem: string | null;
}

export interface ResourceView {
  resource: Resource;
  /** `<kind>/<id>`, or `active-agent/<id>` for an agent that runs with it. */
  usedBy: string[];
  /** Secrets only: whether the runtime finds a value. */
  hasValue: boolean | null;
}

export interface ProviderCheck {
  ok: boolean;
  models: string[];
  error: string | null;
  checkedAt: string;
}

export interface McpCheck {
  ok: boolean;
  tools: { name: string; description: string | null }[];
  error: string | null;
}

export interface AgentCard {
  name: string;
  url: string;
  description?: string;
  version?: string;
  skills?: { id: string; name: string; description?: string }[];
}

export interface A2aCheck {
  card: AgentCard | null;
  error: string | null;
}

export interface Problem {
  severity: 'ERROR' | 'WARNING';
  field: string;
  message: string;
}

export type VersionStatus =
  'DRAFT' | 'VALIDATED' | 'PUBLISHED' | 'ACTIVE' | 'DEPRECATED' | 'ARCHIVED';

export interface Version {
  agentId: string;
  version: number;
  status: VersionStatus;
  contentHash: string;
  note: string | null;
  createdBy: string;
  createdAt: string;
  activatedAt: string | null;
}

export interface Publication {
  /** Null when the configuration has errors. */
  version: Version | null;
  problems: Problem[];
}

export interface PublishedAgent {
  agentId: string;
  version: string;
  description: string | null;
  a2a: boolean;
}

export interface ToolInventory {
  tools: {
    id: string;
    name: string;
    /** Null for a tool of the runtime itself. */
    server: string | null;
    description: string | null;
    usedBy: string[];
  }[];
  unavailableServers: Record<string, string>;
}

export type ExecutionStatus = 'RUNNING' | 'COMPLETED' | 'FAILED';

export interface Execution {
  id: string;
  traceId: string;
  tenantId: string;
  agentId: string;
  agentVersion: string | null;
  principal: string;
  status: ExecutionStatus;
  model: string | null;
  modelCalls: number;
  toolCalls: number;
  inputTokens: number;
  outputTokens: number;
  input: string | null;
  output: string | null;
  error: string | null;
  startedAt: string;
  finishedAt: string | null;
}

export interface ExecutionDetail {
  execution: Execution;
  events: {
    at: string;
    type: 'MODEL_CALL' | 'MODEL_FAILED' | 'TOOL_CALL' | 'TOOL_DENIED' | 'APPROVAL';
    subject: string | null;
    detail: string | null;
  }[];
}

export interface Approval {
  id: string;
  executionId: string;
  tenantId: string;
  agentId: string;
  requestedBy: string;
  toolId: string;
  toolInput: string;
  policyId: string | null;
  reason: string | null;
  status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'EXPIRED';
  createdAt: string;
  expiresAt: string;
  decidedBy: string | null;
  decidedAt: string | null;
  comment: string | null;
}

export interface AuditEntry {
  at: string;
  principal: string;
  action: string;
  resourceKind: string;
  resourceId: string;
  detail: string | null;
}

export interface Dashboard {
  /** Runs of the last 24 hours. */
  executions: Partial<Record<ExecutionStatus, number>>;
  pendingApprovals: number;
  activeAgents: PublishedAgent[];
  /** The last check of each provider since the runtime started. */
  providers: Record<string, ProviderCheck>;
}

export interface Settings {
  integrated: boolean;
  aiProvider: string;
  modelRoles: string[];
  guardrails: string[];
  a2a: boolean;
  a2aBaseUrl: string | null;
  authentication: boolean;
  secretStorage: boolean;
  secretEnvNames: string[];
  secretDirectory: string | null;
  database: 'POSTGRESQL' | 'FILE' | 'MEMORY';
}
