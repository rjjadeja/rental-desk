import { describe, expect, it } from 'vitest';
import { IdempotencyKeys } from './idempotency';

describe('IdempotencyKeys', () => {
  it('gives the same key for the same content', () => {
    const keys = new IdempotencyKeys();
    expect(keys.keyFor({ amount: '10.00' })).toBe(keys.keyFor({ amount: '10.00' }));
  });

  it('gives a new key when the content changes', () => {
    const keys = new IdempotencyKeys();
    const first = keys.keyFor({ amount: '10.00' });
    expect(keys.keyFor({ amount: '20.00' })).not.toBe(first);
  });

  it('gives a new key after a success, even for equal content', () => {
    const keys = new IdempotencyKeys();
    const first = keys.keyFor({ amount: '10.00' });
    keys.reset();
    expect(keys.keyFor({ amount: '10.00' })).not.toBe(first);
  });

  it('writes keys in the form the API asks for', () => {
    expect(new IdempotencyKeys().keyFor({})).toMatch(/^[A-Za-z0-9_-]{8,100}$/);
  });
});
