import type { StatusKind } from '@openjcockpit/ui';
import type { ExecutionStatus } from '../types';

export const EXECUTION_CHIP: Record<ExecutionStatus, StatusKind> = {
  RUNNING: 'active',
  COMPLETED: 'ok',
  FAILED: 'error',
};
