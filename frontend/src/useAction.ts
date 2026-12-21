import { useCallback, useState } from 'react';
import { useShowToast } from './ToastContext';
import { useErrorText } from './useErrorText';

/** Runs an async action: success becomes a toast (unless there is no text for it), a failure stays as `error` until dismissed or the next run. */
export function useAction() {
  const errorText = useErrorText();
  const showToast = useShowToast();
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  const run = useCallback(
    async (action: () => Promise<void>, success?: string) => {
      setError(null);
      setPending(true);
      try {
        await action();
        if (success) showToast(success);
      } catch (e) {
        setError(errorText(e));
      } finally {
        setPending(false);
      }
    },
    [errorText, showToast],
  );

  const clear = useCallback(() => setError(null), []);

  return { run, error, pending, clear };
}
