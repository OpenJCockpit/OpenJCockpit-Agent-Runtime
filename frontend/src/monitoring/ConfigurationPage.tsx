import { useTranslation } from '@openjcockpit/i18n';
import { Panel, PanelBody, PanelHeader, PanelTitle, StatusMessage } from '@openjcockpit/ui';
import { RuntimeQuery } from '../RuntimeQuery';
import type { Settings } from '../types';
import { useRuntimeQuery } from '../useRuntime';
import { Facts } from './Facts';

/** How the runtime was started. */
export function ConfigurationPage() {
  const { t } = useTranslation('agentRuntime');
  const settings = useRuntimeQuery<Settings>('settings');
  const onOff = (on: boolean) => (on ? t('settings.on') : t('settings.off'));
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t('kinds.settings.title')}</PanelTitle>
      </PanelHeader>
      <PanelBody>
        <StatusMessage>{t('kinds.settings.hint')}</StatusMessage>
        <RuntimeQuery query={settings} loadFailed={t('settings.loadFailed')}>
          {(loaded) => (
            <Facts
              facts={[
                [
                  t('settings.mode'),
                  loaded.integrated ? t('settings.integrated') : t('settings.standalone'),
                ],
                [t('settings.authentication'), onOff(loaded.authentication)],
                [t('settings.database'), t(`settings.databases.${loaded.database}`)],
                [t('settings.aiProvider'), loaded.aiProvider],
                [t('settings.modelRoles'), loaded.modelRoles.join(', ')],
                [t('settings.guardrails'), loaded.guardrails.join(', ')],
                [t('settings.a2a'), onOff(loaded.a2a)],
                [t('settings.a2aBaseUrl'), loaded.a2aBaseUrl],
                [t('settings.secretStorage'), onOff(loaded.secretStorage)],
                [t('settings.secretEnvNames'), loaded.secretEnvNames.join(', ')],
                [t('settings.secretDirectory'), loaded.secretDirectory],
              ]}
            />
          )}
        </RuntimeQuery>
      </PanelBody>
    </Panel>
  );
}
