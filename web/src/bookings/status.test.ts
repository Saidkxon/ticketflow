import { describe, expect, it } from 'vitest';
import { statusVariant } from './status';

describe('statusVariant', () => {
  it('is confirmed only for CONFIRMED', () => {
    expect(statusVariant('CONFIRMED')).toBe('confirmed');
  });

  it('is pending while the booking still needs the customer (HELD, PAYMENT_PENDING)', () => {
    expect(statusVariant('HELD')).toBe('pending');
    expect(statusVariant('PAYMENT_PENDING')).toBe('pending');
  });

  it('is ended for CANCELLED and EXPIRED', () => {
    expect(statusVariant('CANCELLED')).toBe('ended');
    expect(statusVariant('EXPIRED')).toBe('ended');
  });
});
