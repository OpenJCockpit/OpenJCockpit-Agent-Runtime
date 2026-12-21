// Every locale must have exactly the keys of English. Plural suffixes may differ: languages have different forms.
import { readdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const dir = fileURLToPath(new URL('../src/locales/', import.meta.url));
const keys = (value, path = '') =>
  typeof value === 'string'
    ? [path.replace(/_(zero|one|two|few|many|other)$/, '')]
    : Object.entries(value).flatMap(([key, child]) => keys(child, path ? `${path}.${key}` : key));
const load = (file) => new Set(keys(JSON.parse(readFileSync(dir + file, 'utf8'))));

const english = load('en.json');
let failed = false;
for (const file of readdirSync(dir)) {
  const locale = load(file);
  for (const key of english) if (!locale.has(key)) report(file, 'misses', key);
  for (const key of locale) if (!english.has(key)) report(file, 'has unknown', key);
}
function report(file, problem, key) {
  failed = true;
  console.error(`${file} ${problem} ${key}`);
}
process.exitCode = failed ? 1 : 0;
