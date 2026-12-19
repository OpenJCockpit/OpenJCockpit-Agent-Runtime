import { federation } from '@module-federation/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';
import { sharedModules } from './.hub/module-federation.shared';

const PORT = 4420;

// The hub pins some libraries exactly, because it builds all its remotes together. This one ships with a runtime that
// may be older or newer than the dashboard, so it accepts any compatible version.
const shared = Object.fromEntries(
  Object.entries(sharedModules).map(([name, options]) => [
    name,
    /^\d/.test(String(options.requiredVersion))
      ? { ...options, requiredVersion: `^${options.requiredVersion}` }
      : options,
  ]),
);

// The plugin rewrites the entry for federation, which tests do not need and jsdom cannot run.
const federationPlugins = process.env.VITEST
  ? []
  : [
      federation({
        name: 'agentRuntime',
        filename: 'remoteEntry.js',
        exposes: { './app': './src/app-entry.ts' },
        shared,
        dts: false,
        manifest: true,
      }),
    ];

export default defineConfig({
  plugins: [react(), ...federationPlugins],
  // Relative: one build is served by the runtime under /management-ui/ and by the platform under
  // /api/agent-runtimes/<id>/ui/, whatever the runtime's id is.
  base: './',
  build: { target: 'esnext', sourcemap: false },
  // The hub libraries are links into another checkout; resolve their dependencies from this project.
  resolve: { preserveSymlinks: true },
  css: {
    modules: { localsConvention: 'camelCaseOnly' },
    preprocessorOptions: { scss: { charset: false } },
  },
  server: {
    port: PORT,
    strictPort: true,
    cors: true,
    origin: `http://localhost:${PORT}`,
    proxy: { '/api': process.env.RUNTIME_URL ?? 'http://localhost:8082' },
  },
  preview: { port: PORT, strictPort: true, cors: true },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/setupTests.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
    coverage: {
      provider: 'v8',
      include: ['src/**/*.{ts,tsx}'],
      exclude: [
        'src/**/*.test.{ts,tsx}',
        'src/**/*.d.ts',
        'src/setupTests.ts',
        'src/testUtils.tsx',
        'src/main.tsx',
      ],
      reporter: ['text-summary', 'json-summary', 'lcov'],
      thresholds: { statements: 100, branches: 100, functions: 100, lines: 100 },
    },
  },
});
