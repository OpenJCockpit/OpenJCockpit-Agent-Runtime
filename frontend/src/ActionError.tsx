import { useEffect, useRef } from 'react';
import { useTranslation } from '@openjcockpit/i18n';
import { StatusMessage } from '@openjcockpit/ui';

/** The failure of an action from `useAction`, scrolled into view because the buttons sit below a long field. */
export function ActionError({ error, onDismiss }: { error: string | null; onDismiss: () => void }) {
  const { t } = useTranslation('agentRuntime');
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (error) ref.current?.scrollIntoView?.({ block: 'nearest' });
  }, [error]);
  if (!error) return null;
  return (
    <div ref={ref}>
      <StatusMessage role="alert" variant="error">
        {error}
        <button type="button" aria-label={t('dismiss')} onClick={onDismiss}>
          ×
        </button>
      </StatusMessage>
    </div>
  );
}
