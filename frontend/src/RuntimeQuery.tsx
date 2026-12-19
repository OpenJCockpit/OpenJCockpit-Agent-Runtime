import type { ComponentProps } from 'react';
import { isServiceUnavailable } from '@openjcockpit/api';
import { useTranslation } from '@openjcockpit/i18n';
import { Button, EmptyState, QueryState } from '@openjcockpit/ui';

type QueryProps<T> = ComponentProps<typeof QueryState<T>>;
type Props<T> = Omit<QueryProps<T>, 'retryLabel' | 'loadingLabel' | 'query'> & {
  query: QueryProps<T>['query'] & { error?: unknown };
};

/** `QueryState` with the shared copy bound, and one empty state for a runtime that is down. */
export function RuntimeQuery<T>(props: Props<T>) {
  const { t } = useTranslation('agentRuntime');
  const { query } = props;
  if (query.data == null && query.isError && isServiceUnavailable(query.error)) {
    return (
      <EmptyState
        title={t('unavailable.title')}
        hint={t('unavailable.hint')}
        action={
          <Button variant="secondary" onClick={() => void query.refetch()}>
            {t('retry')}
          </Button>
        }
      />
    );
  }
  return <QueryState<T> retryLabel={t('retry')} loadingLabel={t('loading')} {...props} />;
}
