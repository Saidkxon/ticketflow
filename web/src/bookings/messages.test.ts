import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/problem';
import { cancelErrorMessage } from './messages';
import { isOpen, statusLabel } from './status';

describe('cancel messages', () => {
  it('explain a booking that is not paid', () => {
    expect(cancelErrorMessage(new ApiError(409, 'BOOKING_NOT_CONFIRMED'))).toContain('not a paid booking');
  });

  it('say how long to wait after a rate limit', () => {
    expect(cancelErrorMessage(new ApiError(429, 'RATE_LIMITED', undefined, [], 7))).toContain('7 seconds');
  });

  it('tell that cancelling twice is safe when the answer is unknown', () => {
    expect(cancelErrorMessage(new Error('network'))).toContain('cancelling twice is safe');
    expect(cancelErrorMessage(new ApiError(500, 'INTERNAL_ERROR'))).toContain('cancelling twice is safe');
  });
});

describe('statuses', () => {
  it('have a name for the customer and say which need the checkout page', () => {
    expect(statusLabel('HELD')).toBe('Waiting for payment');
    expect(statusLabel('PAYMENT_PENDING')).toBe('Payment is being processed');
    expect(statusLabel('CONFIRMED')).toBe('Confirmed');
    expect(statusLabel('EXPIRED')).toBe('Expired');
    expect(statusLabel('CANCELLED')).toBe('Cancelled');
    expect(['HELD', 'PAYMENT_PENDING', 'CONFIRMED', 'EXPIRED', 'CANCELLED'].filter((s) => isOpen(s as never))).toEqual([
      'HELD',
      'PAYMENT_PENDING',
    ]);
  });
});
