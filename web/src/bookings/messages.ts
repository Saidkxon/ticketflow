import { ApiError } from '../api/problem';

/** What the person is told when cancelling is refused or fails. The UI switches on the code, never on the text. */
export function cancelErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'BOOKING_NOT_CONFIRMED':
        return 'This booking cannot be cancelled: it is not a paid booking (any more).';
      case 'SEATS_BUSY':
        return 'Many people are booking right now. Nothing was changed. Please try again in a moment.';
      case 'UNAUTHENTICATED':
        return 'Your session has ended. Please sign in again.';
      case 'NOT_FOUND':
        return 'This booking does not exist or is not yours.';
      case 'RATE_LIMITED':
        return error.retryAfterSeconds
          ? `Too many requests. Please wait ${error.retryAfterSeconds} seconds and try again.`
          : 'Too many requests. Please wait a moment and try again.';
    }
  }
  return 'The booking could not be cancelled. Please check this page again, then try again: cancelling twice is safe and refunds once.';
}
