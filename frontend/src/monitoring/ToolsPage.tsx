import { Link } from 'react-router';
import { useTranslation } from '@openjcockpit/i18n';
import {
  DataTable,
  EmptyState,
  Panel,
  PanelBody,
  PanelHeader,
  PanelTitle,
  StatusMessage,
} from '@openjcockpit/ui';
import { RuntimeQuery } from '../RuntimeQuery';
import type { ToolInventory } from '../types';
import { useRuntimePaths, useRuntimeQuery } from '../useRuntime';

/** Every tool an agent can be given: the runtime's own and those of the MCP servers. */
export function ToolsPage() {
  const { t } = useTranslation('agentRuntime');
  const paths = useRuntimePaths();
  const inventory = useRuntimeQuery<ToolInventory>('tools');
  return (
    <Panel>
      <PanelHeader>
        <PanelTitle>{t('kinds.tools.title')}</PanelTitle>
      </PanelHeader>
      <PanelBody>
        <StatusMessage>{t('kinds.tools.hint')}</StatusMessage>
        <RuntimeQuery query={inventory} loadFailed={t('tools.loadFailed')}>
          {({ tools, unavailableServers }) => (
            <>
              {Object.entries(unavailableServers).map(([server, reason]) => (
                <StatusMessage key={server} variant="error">
                  <Link to={paths.detail('mcp-servers', server)}>{server}</Link>:{' '}
                  {t('tools.unavailable', { reason })}
                </StatusMessage>
              ))}
              {tools.length === 0 ? (
                <EmptyState title={t('tools.empty')} hint={t('tools.emptyHint')} />
              ) : (
                <DataTable>
                  <thead>
                    <tr>
                      <th>{t('tools.tool')}</th>
                      <th>{t('tools.from')}</th>
                      <th>{t('tools.description')}</th>
                      <th>{t('tools.usedBy')}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {tools.map((tool) => (
                      <tr key={tool.id}>
                        <td>{tool.id}</td>
                        <td>
                          {tool.server ? (
                            <Link to={paths.detail('mcp-servers', tool.server)}>{tool.server}</Link>
                          ) : (
                            t('tools.runtime')
                          )}
                        </td>
                        <td>{tool.description}</td>
                        <td>
                          {tool.usedBy.map((id) => (
                            <div key={id}>
                              <Link to={paths.detail('agent-bindings', id)}>{id}</Link>
                            </div>
                          ))}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </DataTable>
              )}
            </>
          )}
        </RuntimeQuery>
      </PanelBody>
    </Panel>
  );
}
