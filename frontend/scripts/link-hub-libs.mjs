// Links the hub's shared libraries (ui, api, i18n, hub-contract) from a checkout of the OpenJCockpit-frontend
// repository, which does not publish them to a registry. `.hub` points at that checkout; node_modules/@openjcockpit/*
// points into it. Runs after every `npm install`. OPENJCOCKPIT_FRONTEND_DIR overrides the default location.
import { existsSync, lstatSync, mkdirSync, rmSync, symlinkSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const LIBS = ['api', 'hub-contract', 'i18n', 'ui'];

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const hub = resolve(root, process.env.OPENJCOCKPIT_FRONTEND_DIR ?? '../../OpenJCockpit-frontend');

if (!existsSync(resolve(hub, 'libs/hub-contract/package.json'))) {
  console.error(
    `No OpenJCockpit-frontend checkout at ${hub}. Clone it next to this repository or set OPENJCOCKPIT_FRONTEND_DIR.`,
  );
  process.exit(1);
}

function link(target, path) {
  // lstat, not exists: a dangling link must be replaced too.
  if (lstatSync(path, { throwIfNoEntry: false })) rmSync(path, { recursive: true });
  symlinkSync(target, path, 'dir');
}

link(hub, resolve(root, '.hub'));
mkdirSync(resolve(root, 'node_modules/@openjcockpit'), { recursive: true });
for (const lib of LIBS) {
  link(resolve(hub, 'libs', lib), resolve(root, 'node_modules/@openjcockpit', lib));
}
console.log(`Linked ${LIBS.length} hub libraries from ${hub}`);
