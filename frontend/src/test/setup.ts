import '@testing-library/jest-dom/vitest';
import { cleanup, configure } from '@testing-library/react';
import { afterAll, afterEach, beforeAll, vi } from 'vitest';
import { resetWake } from '../server/wake';
import { contractViolations, server } from './server';

// The first screen of a file loads its code on demand, which is slow on a busy machine.
configure({ asyncUtilTimeout: 8_000 });

beforeAll(() => {
  server.listen({ onUnhandledFrame: 'error' });
  // jsdom has no modal dialogs and no scrolling.
  HTMLDialogElement.prototype.showModal = function showModal() {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function close() {
    this.open = false;
  };
  window.scrollTo = () => undefined;
});

afterEach(() => {
  cleanup();
  server.resetHandlers();
  localStorage.clear();
  resetWake();
  vi.useRealTimers();
  const violations = contractViolations.splice(0);
  if (violations.length > 0) {
    throw new Error(`Not what openapi.yaml says:\n${violations.join('\n')}`);
  }
});

afterAll(() => {
  server.close();
});
