import type en from './locales/en.json';

declare module '@openjcockpit/i18n' {
  interface Resources {
    agentRuntime: (typeof en)['agentRuntime'];
  }
}
