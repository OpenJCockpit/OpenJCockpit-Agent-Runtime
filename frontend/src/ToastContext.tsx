import { createContext, useContext, type ReactNode } from 'react';
import { useTranslation } from '@openjcockpit/i18n';
import { ToastRegion, useToasts } from '@openjcockpit/ui';

type Show = (message: ReactNode) => void;

const ToastContext = createContext<Show>(() => undefined);

/** Shows a success message that survives navigation, because the shell owns it. */
export function useShowToast(): Show {
  return useContext(ToastContext);
}

/** Owns the toast region of the shell and lets any page below it raise a toast. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const { t } = useTranslation('agentRuntime');
  const { toasts, show, dismiss } = useToasts();
  return (
    <ToastContext.Provider value={show}>
      {children}
      <ToastRegion toasts={toasts} onDismiss={dismiss} dismissLabel={t('dismiss')} />
    </ToastContext.Provider>
  );
}
