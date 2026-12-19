import { Link } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import { StatusMessage } from '@openjcockpit/ui';
import type { Kind } from '../sections';
import { useRuntimePaths } from '../useRuntime';

/** Links to what needs a resource, which is also why it cannot be deleted. */
export function UsedBy({ users }: { users: string[] }) {
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  if (users.length === 0) return null;
  return (
    <div>
      <StatusMessage>{t('resource.usedBy')}</StatusMessage>
      <ul>
        {users.map((user) => {
          const [kind, id] = user.split('/') as [Kind | 'active-agent', string];
          return (
            <li key={user}>
              {kind === 'active-agent' ? (
                <Link to={paths.agentTab(id, 'versions')}>{t('resource.activeAgent', { id })}</Link>
              ) : (
                <Link to={paths.detail(kind, id)}>
                  {t(`kinds.${kind}.title`)}: {id}
                </Link>
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
