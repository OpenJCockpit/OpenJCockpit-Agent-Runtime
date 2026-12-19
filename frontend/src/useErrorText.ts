import { useCallback } from 'react';
import { ApiError } from '@openjcockpit/api';
import { useTranslation } from '@openjcockpit/i18n';

const TRANSLATED = [
  'DEFINITION_CHANGED',
  'DEFINITION_EXISTS',
  'DEFINITIONS_READ_ONLY',
  'RESOURCE_EXISTS',
  'SECRET_STORE_UNAVAILABLE',
  'TOO_MANY_TEST_RUNS',
] as const;

/** Failures whose reason comes from the runtime. */
const WITH_REASON = [
  'DEFINITION_INVALID',
  'RESOURCE_INVALID',
  'RESOURCE_IN_USE',
  'AGENT_NOT_RUNNABLE',
] as const;

/** Text for a failed request, in the user's language for the failures the runtime names. */
export function useErrorText(): (error: unknown) => string {
  const { t } = useTranslation('agentRuntime');
  return useCallback(
    (error: unknown) => {
      if (!(error instanceof ApiError)) return String(error);
      const withReason = WITH_REASON.find((known) => known === error.code);
      if (withReason) return t(`errors.${withReason}`, { reason: error.message });
      const code = TRANSLATED.find((known) => known === error.code);
      return code ? t(`errors.${code}`) : error.message;
    },
    [t],
  );
}
