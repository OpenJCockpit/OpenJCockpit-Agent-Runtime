import { Suspense } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router';
import { useHubHeader } from '@openjcockpit/hub-contract';
import { useTranslation } from '@openjcockpit/i18n';
import {
  HubPage,
  Skeleton,
  StatusMessage,
  TabNav,
  cx,
  tabActiveClass,
  tabClass,
} from '@openjcockpit/ui';
import { GROUPS } from '../sections';
import { ToastProvider } from '../ToastContext';
import { RUNTIMES_PATH, useAdmin, useRuntimeInfo, useRuntimePaths } from '../useRuntime';
import styles from './RuntimeShell.module.scss';

/** Stands in for a lazy page, shaped like a panel so the layout does not jump. */
function PageSkeleton() {
  const { t } = useTranslation('agentRuntime');
  return (
    <div className={styles.skeleton} role="status" aria-live="polite">
      <span className={styles.visuallyHidden}>{t('loading')}</span>
      <Skeleton width="40%" height="1.4em" />
      <Skeleton height="5em" />
      <Skeleton height="5em" />
    </div>
  );
}

const tabState = ({ isActive }: { isActive: boolean }) => cx(tabClass, isActive && tabActiveClass);

/** Page chrome shared by every page: the host header, the runtime's name and the tabs. */
export function RuntimeShell() {
  const { t } = useTranslation('agentRuntime');
  const navigate = useNavigate();
  const paths = useRuntimePaths();
  const info = useRuntimeInfo().data;
  const admin = useAdmin();
  const back = paths.runtimeId ? RUNTIMES_PATH : paths.dashboard;
  const { pathname } = useLocation();
  const open = GROUPS.find(({ sections }) =>
    sections.some((section) => `${pathname}/`.startsWith(`${paths.list(section)}/`)),
  );

  return (
    <HubPage
      eyebrow={t('title')}
      title={info?.name ?? paths.runtimeId ?? t('runtime')}
      subtitle={
        paths.runtimeId && (
          <Link className={styles.back} to={RUNTIMES_PATH}>
            {t('allRuntimes')}
          </Link>
        )
      }
      header={useHubHeader()}
      onBack={() => void navigate(back)}
      backTitle={t('back')}
      tabs={
        <>
          <TabNav secondary className={styles.tabs} aria-label={t('tabs')}>
            <NavLink to={paths.dashboard} end className={tabState}>
              {t('dashboard.tab')}
            </NavLink>
            {GROUPS.map((group) => (
              <Link
                key={group.id}
                to={paths.list(group.sections[0]!)}
                className={tabState({ isActive: group === open })}
              >
                {t(`groups.${group.id}`)}
              </Link>
            ))}
          </TabNav>
          {open && (
            <TabNav secondary className={styles.tabs} aria-label={t(`groups.${open.id}`)}>
              {open.sections.map((section) => (
                <NavLink key={section} to={paths.list(section)} className={tabState}>
                  {t(`kinds.${section}.title`)}
                </NavLink>
              ))}
            </TabNav>
          )}
        </>
      }
    >
      {!admin && <StatusMessage>{t('readOnly.role')}</StatusMessage>}
      {admin && info?.writable === false && <StatusMessage>{t('readOnly.mount')}</StatusMessage>}
      <ToastProvider>
        <div className={styles.content}>
          <Suspense fallback={<PageSkeleton />}>
            <Outlet />
          </Suspense>
        </div>
      </ToastProvider>
    </HubPage>
  );
}
