import type { Plugin } from 'vite';

/**
 * The CSS minifier can merge `font` and `font-stretch` of one rule into a shorthand with a
 * percentage. Browsers drop that rule without an error, so the build stops instead.
 */
export function rejectInvalidFontShorthand(): Plugin {
  return {
    name: 'reject-invalid-font-shorthand',
    apply: 'build',
    generateBundle(_, bundle) {
      for (const file of Object.values(bundle)) {
        if (file.type !== 'asset' || !file.fileName.endsWith('.css')) continue;
        const invalid = /[{;]font:[^;}]*\d%\s[^;}]*/.exec(String(file.source));
        if (invalid) this.error(`Browsers ignore this rule: ${invalid[0].slice(1)}`);
      }
    },
  };
}
