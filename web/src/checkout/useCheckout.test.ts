import { describe, expect, it } from 'vitest';
import { pollDelay } from './useCheckout';

describe('pollDelay (ADR-0011)', () => {
  it('starts at 2 seconds and backs off to at most 5 seconds', () => {
    expect([0, 1, 2, 3, 4, 5, 6, 7, 50].map(pollDelay)).toEqual([2000, 2500, 3000, 3500, 4000, 4500, 5000, 5000, 5000]);
  });
});
