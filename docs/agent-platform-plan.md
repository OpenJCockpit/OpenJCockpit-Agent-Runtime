# Agent platform: analysis and implementation plan

Goal: the runtime manages, binds, validates, publishes and runs agents on its own, with Embabel as the engine. LiteLLM,
the OpenJCockpit agent service and OPA stay supported, as options.

The specification this follows was received up to the start of section 8 (gateway coexistence). Later sections are not
covered here yet.

## What was there

| Area | State before | Decision |
|---|---|---|
| Embabel execution (`ConfiguredDefinitionAgent`, `AgentRunService`) | Complete | Extended, not replaced |
| Agent and skill Markdown, `LocalSkillInventory` | Complete | Kept as is; a binding refers to them |
| Definition resolution, tenant bindings, last-known-good | Complete | Kept; a published agent is looked up first |
| `ToolRegistry`, `SnapshotBoundTool` | Complete for built-in tools | Reused; MCP tools are bound as `RegisteredAgentTool` |
| Guardrails (`GuardrailExecutor`) | Only `pii-protection`, in code | Configurable guardrails implement the same interface |
| Policies | Only remote (agent service, OPA); standalone denied every tool | Local policies added; the remote decision stays required when configured |
| LLM providers | One `AI_PROVIDER` for the whole application | Providers and model profiles per agent; the old roles stay usable as a profile |
| MCP | Only git tools through LiteLLM | Direct MCP connections added |
| Inbound A2A, Agent Cards | Blocking and task calls, no streaming | Kept; a binding decides whether an agent is published |
| Execution registry | In memory, one hour | Kept for idempotency; persistent history added |
| MCP server, guardrail and policy files | Stored only | Now typed resources the runtime acts on |
| Versions, secrets, approvals, audit | Missing | Added |

## Verified framework facts

- Embabel 1.5.5: `LlmOptions.fromCriteria(new PreResolvedModelSelectionCriteria<>(llmService))` runs a call on a given
  model without registering a bean.
- Embabel swallows exceptions of a `ToolLoopInspector`, so limits cannot be enforced there. A `ChatModel` decorator can.
- A fallback inside the `ChatModel` repeats one model call, never a tool call.
- Spring AI 2.1.0 has native models for OpenAI, Azure (`microsoftFoundry`), Anthropic, Ollama and Gemini
  (`spring-ai-google-genai`).
- MCP SDK 2.2.1: `McpClient.sync` over streamable HTTP and SSE.

## Design

```text
files  <definition root>/agents, skills                  Markdown, unchanged
       <definition root>/mcp-servers, guardrails, policies   Markdown with a typed spec in the frontmatter
       <definition root>/llm-providers, model-profiles, secrets, agent-bindings, a2a-agents   YAML
table  agent_versions     immutable snapshot of a binding and all it refers to, with its lifecycle state
       executions, execution_events, approval_requests, audit_log, secret_values

binding -> AgentSnapshots.capture -> agent_versions -> AgentAssembler.assemble -> PreparedAgent -> Embabel
```

- A snapshot holds everything except secret values. Secrets are read when a run starts.
- Disabling a provider or MCP server stops new runs of published agents at once. Mandatory policies are always read live.
- A tool call is denied unless a policy allows it.
- The published agent's id is the binding's name, so one agent definition can have several bindings.

## Progress

- [x] Analysis
- [x] Resource store, typed specs, reference checks
- [x] Secrets
- [x] LLM providers, model profiles, fallback
- [x] MCP connections
- [x] Guardrails, policies, approvals
- [x] Snapshots, versions, lifecycle, execution
- [x] Execution history, audit log, dashboard
- [x] Management API
- [x] Management frontend
- [x] Tests and documentation
- [x] Check in the running stack
