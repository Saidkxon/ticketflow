import { describe, expect, it } from 'vitest';
import { ApiError } from '../api/problem';
import { bookingChanged, payErrorMessage } from './messages';

const error = (code: string, retryAfter?: number) => new ApiError(409, code, undefined, [], retryAfter);

describe('payment messages', () => {
  it('say that nothing was charged when the payment service is down', () => {
    expect(payErrorMessage(error('PAYMENT_UNAVAILABLE'))).toContain('Nothing was charged');
  });

  it('say how long to wait after a rate limit', () => {
    expect(payErrorMessage(error('RATE_LIMITED', 12))).toContain('12 seconds');
    expect(payErrorMessage(error('RATE_LIMITED'))).toContain('a moment');
  });

  it('have a text for an unknown failure and for one that is not an API error', () => {
    expect(payErrorMessage(error('SOMETHING_NEW'))).toContain('Something went wrong');
    expect(payErrorMessage(new Error('boom'))).toContain('Something went wrong');
  });

  it('know which refusals mean that the booking is not what the page thought', () => {
    for (const code of ['BOOKING_NOT_ACTIVE', 'BOOKING_ALREADY_CONFIRMED', 'PAYMENT_IN_PROGRESS', 'NOT_FOUND']) {
      expect(bookingChanged(error(code))).toBe(true);
    }
    expect(bookingChanged(error('PAYMENT_UNAVAILABLE'))).toBe(false);
    expect(bookingChanged(new Error('x'))).toBe(false);
  });
});
