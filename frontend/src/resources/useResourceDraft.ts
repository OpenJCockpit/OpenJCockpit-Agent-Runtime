import { useState } from 'react';
import type { Metadata, Resource, Spec } from '../types';
import { withValue } from './resourceFields';

/** Unsaved settings, with the revision they were based on: a reload in the background must not hide a conflict. */
export interface Draft {
  metadata: Metadata;
  spec: Spec;
  notes: string;
  secretValue: string;
  revision: string | null;
}

const toDraft = ({ metadata, spec, notes, revision }: Resource): Draft => ({
  metadata,
  spec: spec ?? {},
  notes: notes ?? '',
  secretValue: '',
  revision,
});

export function useResourceDraft(saved: Resource) {
  const [draft, setDraft] = useState<Draft | null>(null);
  const [resets, setResets] = useState(0);
  const update = (change: (current: Draft) => Draft) =>
    setDraft((current) => change(current ?? toDraft(saved)));
  return {
    value: draft ?? toDraft(saved),
    dirty: draft !== null,
    /** Someone else changed it since this edit began. */
    conflict: draft !== null && draft.revision !== saved.revision,
    /** Changes when fields must show other values than the user typed. */
    formKey: `${resets}:${(draft ?? saved).revision}`,
    change: (part: Partial<Draft>) => update((current) => ({ ...current, ...part })),
    changeMetadata: (part: Partial<Metadata>) =>
      update((current) => ({ ...current, metadata: { ...current.metadata, ...part } })),
    changeSpec: (path: string, value: unknown) =>
      update((current) => ({ ...current, spec: withValue(current.spec, path, value) })),
    reset: () => {
      setDraft(null);
      setResets((count) => count + 1);
    },
  };
}

export type ResourceDraft = ReturnType<typeof useResourceDraft>;
