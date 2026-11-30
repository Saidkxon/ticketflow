import type { components } from './booking.schema';
import { toApiError } from './problem';

// Types come from contracts/booking.openapi.yaml (run "npm run generate:api" after a contract change).
export type Booking = components['schemas']['Booking'];
export type BookingSeat = components['schemas']['BookingSeat'];
export type BookingPage = components['schemas']['BookingPage'];

/** fetch with the access token; the session store provides it (ADR-0004). */
export type Fetcher = (input: string, init?: RequestInit) => Promise<Response>;

/** The newest bookings the lookup of an active hold reads (the server allows at most 50 per page). */
const LOOKUP_PAGE_SIZE = 50;

async function readJson<T>(response: Response): Promise<T> {
  if (!response.ok) {
    throw await toApiError(response);
  }
  return (await response.json()) as T;
}

/**
 * Holds seats (ADR-0012). The Idempotency-Key makes a retry safe: the same key with the same seats answers with the
 * same booking and holds nothing twice (ADR-0009, part C).
 */
export async function holdSeats(
  fetcher: Fetcher,
  eventId: string,
  seatIds: readonly string[],
  idempotencyKey: string,
): Promise<Booking> {
  return readJson<Booking>(
    await fetcher('/api/v1/bookings', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify({ eventId, seatIds }),
    }),
  );
}

/** Gives the seats of a hold back. Repeating it is fine: a released hold answers 200 again. */
export async function releaseHold(fetcher: Fetcher, bookingId: string): Promise<Booking> {
  return readJson<Booking>(await fetcher(`/api/v1/bookings/${encodeURIComponent(bookingId)}/release`, { method: 'POST' }));
}

/** One booking of the customer. A booking of somebody else is a 404, like one that does not exist. */
export async function getBooking(fetcher: Fetcher, bookingId: string, signal?: AbortSignal): Promise<Booking> {
  return readJson<Booking>(await fetcher(`/api/v1/bookings/${encodeURIComponent(bookingId)}`, { signal }));
}

/** One page of the customer's bookings, newest first (any status). Pages count from 0; the size is at most 50. */
export async function listMyBookings(fetcher: Fetcher, page: number, size: number, signal?: AbortSignal): Promise<BookingPage> {
  return readJson<BookingPage>(await fetcher(`/api/v1/bookings?page=${page}&size=${size}`, { signal }));
}

/**
 * Cancels a confirmed booking: its seats are free again and the whole amount is refunded (FR-9). Repeating it after a lost
 * answer is safe: a booking that was cancelled answers 200 again and asks for no second refund.
 */
export async function cancelBooking(fetcher: Fetcher, bookingId: string): Promise<Booking> {
  return readJson<Booking>(await fetcher(`/api/v1/bookings/${encodeURIComponent(bookingId)}/cancel`, { method: 'POST' }));
}

/**
 * Starts the payment of a hold (answer 202: the payment is not decided yet; read the booking again to see how it ends).
 * `testCard` is the number of a test card of the simulated provider; no real card number is ever sent from the web app.
 * There is no Idempotency-Key: the server refuses a second payment while one runs (ADR-0006, note of PR 25).
 */
export async function startPayment(fetcher: Fetcher, bookingId: string, testCard: string): Promise<Booking> {
  return readJson<Booking>(
    await fetcher(`/api/v1/bookings/${encodeURIComponent(bookingId)}/pay`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ testCard }),
    }),
  );
}

/**
 * The customer's live hold on an event, or null: HELD (the seats wait for a payment) or PAYMENT_PENDING (a payment
 * runs). A hold whose deadline has passed is already EXPIRED in the answer. Booking has no filter by event yet, so this
 * reads the newest bookings of the customer; a hold is always among the newest unless 50 later bookings exist (a
 * filter on the server is on the Phase 5 list).
 */
export async function findActiveHold(fetcher: Fetcher, eventId: string, signal?: AbortSignal): Promise<Booking | null> {
  const page = await readJson<BookingPage>(await fetcher(`/api/v1/bookings?page=0&size=${LOOKUP_PAGE_SIZE}`, { signal }));
  return page.items.find((booking) => booking.eventId === eventId && (booking.status === 'HELD' || booking.status === 'PAYMENT_PENDING')) ?? null;
}
