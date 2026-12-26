import { useSyncExternalStore } from 'react';
import { apiUrl } from '../api/config';

/**
 * The host stops the server when nobody uses it, and starting it again takes about a minute.
 * This keeps one shared picture of that: requests that failed wait here, and the screen
 * explains the pause.
 */
export type WakeState = 'awake' | 'waking' | 'unreachable';

const POLL_MS = 5_000;
/** Most starts take one to one and a half minutes. Now and then the host needs several tries. */
const GIVE_UP_MS = 300_000;
const SLOW_MS = 3_000;
/** After this long without an answer the server may have gone back to sleep. */
const STALE_MS = 10 * 60_000;

let state: WakeState = 'awake';
let startedAt = 0;
let lastAnswerAt: number | null = null;
let waiting: Promise<boolean> | null = null;
let pollTimer: ReturnType<typeof setTimeout> | undefined;
let finish: ((awake: boolean) => void) | undefined;
const listeners = new Set<() => void>();

function setState(next: WakeState) {
  state = next;
  listeners.forEach((listener) => {
    listener();
  });
}

function end(awake: boolean) {
  clearTimeout(pollTimer);
  const resolve = finish;
  finish = undefined;
  waiting = null;
  setState(awake ? 'awake' : 'unreachable');
  resolve?.(awake);
}

async function poll() {
  const healthy = await fetch(apiUrl('/health'), { signal: AbortSignal.timeout(POLL_MS * 4) })
    .then((response) => response.ok)
    .catch(() => false);
  if (!finish) return;
  if (healthy) {
    answered();
  } else if (Date.now() - startedAt >= GIVE_UP_MS) {
    end(false);
  } else {
    pollTimer = setTimeout(() => void poll(), POLL_MS);
  }
}

/** Resolves to true once the server answers, or to false after 5 minutes. */
export function waitForServer(): Promise<boolean> {
  waiting ??= new Promise<boolean>((resolve) => {
    finish = resolve;
    startedAt = Date.now();
    setState('waking');
    void poll();
  });
  return waiting;
}

export function answered(): void {
  lastAnswerAt = Date.now();
  if (finish || state !== 'awake') end(true);
}

function answeredRecently(): boolean {
  return lastAnswerAt !== null && Date.now() - lastAnswerAt < STALE_MS;
}

/** How long to wait for an answer. A sleeping server holds the first request while it starts. */
export function answerLimitMs(): number {
  return answeredRecently() ? 30_000 : 100_000;
}

/** Starts the notice when the first request after a quiet time takes longer than 3 seconds. */
export function watchSlowRequest(): () => void {
  if (answeredRecently()) return () => undefined;
  const timer = setTimeout(() => void waitForServer(), SLOW_MS);
  return () => {
    clearTimeout(timer);
  };
}

export function resetWake(): void {
  clearTimeout(pollTimer);
  finish = undefined;
  waiting = null;
  lastAnswerAt = null;
  setState('awake');
}

export function useWakeState(): WakeState {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => state,
  );
}
