import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';
import { rejectInvalidFontShorthand } from './vite.fonts';

// The mock service worker lives outside `public`, so a production build can never ship it.
export default defineConfig(({ mode }) => ({
  plugins: [react(), rejectInvalidFontShorthand()],
  publicDir: mode === 'mock' ? 'mocks-public' : false,
  server: { port: 5181, strictPort: true },
  preview: { port: 5181, strictPort: true },
  build: { sourcemap: false, target: 'es2022' },
  test: {
    environment: 'jsdom',
    environmentOptions: { jsdom: { url: 'http://localhost:5181' } },
    setupFiles: ['src/test/setup.ts'],
    maxWorkers: 2,
    testTimeout: 20_000,
    restoreMocks: true,
    env: { VITE_API_BASE_URL: 'http://api.test' },
  },
}));
