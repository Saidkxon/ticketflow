import { ApiError } from '../api/problem';

/** What the person is told when starting a payment is refused. The UI switches on the code, never on the text. */
export function payErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'PAYMENT_ATTEMPTS_EXHAUSTED':
        return 'All 3 payment attempts for this booking are used. Your seats will be released.';
      case 'PAYMENT_UNAVAILABLE':
        return 'The payment service is not available right now. Nothing was charged. Please try again in a moment.';
      case 'SEATS_BUSY':
        return 'Many people are booking right now. Nothing was charged. Please try again in a moment.';
      case 'UNAUTHENTICATED':
        return 'Your session has ended. Please sign in again; your booking is kept until its time runs out.';
      case 'RATE_LIMITED':
        return error.retryAfterSeconds
          ? `Too many requests. Please wait ${error.retryAfterSeconds} seconds and try again.`
          : 'Too many requests. Please wait a moment and try again.';
      case 'INVALID_REQUEST':
        return 'This payment cannot be started. Please choose a test card and try again.';
      case 'UPSTREAM_UNAVAILABLE':
      case 'UPSTREAM_TIMEOUT':
        return 'The booking service is not answering right now. Please check again in a moment: if a payment was started, this page will show it.';
    }
  }
  return 'Something went wrong. Please check again in a moment: if a payment was started, this page will show it.';
}

/** The codes after which the booking itself must be read again, because it is not what the page thought. */
export function bookingChanged(error: unknown): boolean {
  return (
    error instanceof ApiError &&
    (error.code === 'BOOKING_NOT_ACTIVE' ||
      error.code === 'BOOKING_ALREADY_CONFIRMED' ||
      error.code === 'PAYMENT_IN_PROGRESS' ||
      error.code === 'NOT_FOUND')
  );
}
