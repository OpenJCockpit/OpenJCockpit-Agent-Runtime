import { Link, useParams } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import { Panel, PanelBody, PanelHeader, PanelTitle } from '@openjcockpit/ui';
import styles from '../form/Form.module.scss';
import { RuntimeQuery } from '../RuntimeQuery';
import type { ResourceKind } from '../sections';
import type { ResourceView } from '../types';
import { useRuntimePaths, useRuntimeQuery } from '../useRuntime';
import { ConnectionCheck, isChecked } from './ConnectionCheck';
import { RESOURCE_FIELDS } from './resourceFields';
import { ResourceForm } from './ResourceForm';
import { UsedBy } from './UsedBy';
import { useResourceEditor } from './useResourceEditor';

export type FormKind = Exclude<ResourceKind, 'agent-bindings'>;

/** One resource: view it, and as an admin change, try or delete it. */
export function ResourcePage({ kind }: { kind: FormKind }) {
  const { resourceId = '' } = useParams();
  const { t } = useTranslation('agentRuntime');
  const view = useRuntimeQuery<ResourceView>(`resources/${kind}/${resourceId}`);
  return (
    <RuntimeQuery query={view} loadFailed={t('resource.loadFailed')}>
      {(loaded) => <ResourceEditor key={resourceId} kind={kind} view={loaded} />}
    </RuntimeQuery>
  );
}

function ResourceEditor({ kind, view }: { kind: FormKind; view: ResourceView }) {
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  const fields = RESOURCE_FIELDS[kind];
  const { draft, canWrite, onSubmit, notices, buttons } = useResourceEditor(view, fields);
  const { id, metadata } = view.resource;
  return (
    <>
      <Panel>
        <PanelHeader>
          <PanelTitle>{metadata.displayName ?? id}</PanelTitle>
          <Link to={paths.list(kind)}>{t('editor.backToList')}</Link>
        </PanelHeader>
        <PanelBody as="form" onSubmit={onSubmit}>
          {notices}
          <fieldset className={styles.plain} disabled={!canWrite}>
            <ResourceForm kind={kind} fields={fields} draft={draft} hasValue={view.hasValue} />
          </fieldset>
          {buttons}
          <UsedBy users={view.usedBy} />
        </PanelBody>
      </Panel>
      {isChecked(kind) && <ConnectionCheck kind={kind} id={id} dirty={draft.dirty} />}
    </>
  );
}
