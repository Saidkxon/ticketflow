import { Link } from 'react-router';
import type { Booking } from '../api/booking';
import { BookingSummary } from './BookingSummary';

/** A booking that is paid. Only shown when the server says CONFIRMED (ADR-0011). The booking ID is the ticket. */
export function Confirmed({ booking }: { booking: Booking }) {
  return (
    <>
      <h1>Your booking is confirmed</h1>
      <p role="status">Thank you. Your seats are yours. We are sending a confirmation to your email.</p>
      <p>
        <strong>Booking reference</strong> (show it at the entrance):
        <br />
        <span className="reference" data-testid="reference">
          {booking.id}
        </span>
      </p>
      <BookingSummary booking={booking} />
      <p>
        <Link to={`/bookings/${encodeURIComponent(booking.id)}`}>View it in My tickets</Link>
        {' · '}
        <Link to="/">Back to the events</Link>
      </p>
    </>
  );
}

/** A hold or a payment that ended without a booking: the time ran out, or no attempt was left. */
export function Ended({ booking }: { booking: Booking }) {
  return (
    <>
      <h1>This booking has ended</h1>
      <p role="alert">
        The time to pay ran out or no payment attempt was left, so your seats were released. If a payment went through
        at the last moment, the money is paid back to your card and you get an email.
      </p>
      <p>
        <Link to={`/events/${encodeURIComponent(booking.eventId)}`}>Choose seats again</Link>
      </p>
    </>
  );
}

/** A confirmed booking that the customer cancelled. */
export function Cancelled({ booking }: { booking: Booking }) {
  return (
    <>
      <h1>This booking was cancelled</h1>
      <p role="status">
        If it was paid, the money is paid back to your card and you get an email when it is sent. The seats are free for
        other people again.
      </p>
      <p>
        <Link to={`/events/${encodeURIComponent(booking.eventId)}`}>Back to the event</Link>
      </p>
    </>
  );
}
