import { useState } from 'react';

function newKey(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('');
}

/**
 * Keeps one idempotency key for as long as the content of a form stays the same, so pressing
 * the button again after a lost answer cannot create a second booking or payment. Other
 * content, or a success, starts a new key.
 */
export class IdempotencyKeys {
  private key = newKey();
  private content: string | null = null;

  keyFor(content: unknown): string {
    const fingerprint = JSON.stringify(content);
    if (this.content !== null && this.content !== fingerprint) this.key = newKey();
    this.content = fingerprint;
    return this.key;
  }

  reset(): void {
    this.key = newKey();
    this.content = null;
  }
}

export function useIdempotencyKeys(): IdempotencyKeys {
  const [keys] = useState(() => new IdempotencyKeys());
  return keys;
}
