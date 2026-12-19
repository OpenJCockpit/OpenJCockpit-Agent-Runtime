import { createConfig } from './.hub/eslint.config.base.js';

// The hub's rules, minus its Nx workspace boundaries: this project is not part of that workspace.
export default createConfig(import.meta.dirname).filter((block) => !block.plugins?.['@nx']);
