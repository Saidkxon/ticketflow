import { Link } from 'react-router';
import type { Booking } from '../api/booking';
import { EventLabel } from '../bookings/EventLabel';
import { BookingSummary } from './BookingSummary';

/** A booking that is paid. Only shown when the server says CONFIRMED (ADR-0011). The booking ID is the ticket. */
export function Confirmed({ booking }: { booking: Booking }) {
  return (
    <>
      <div className="outcome-head outcome-head-good" aria-hidden="true">
        <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round">
          <path d="m5 12.5 4.5 4.5L19 7.5" />
        </svg>
      </div>
      <h1>Your booking is confirmed</h1>
      <p role="status">Thank you. Your seats are yours. We are sending a confirmation to your email.</p>
      <div className="ticket-card">
        <div className="ticket-card-top">
          <EventLabel eventId={booking.eventId} detail />
        </div>
        <div className="ticket-card-stub">
          <div className="ticket-card-reference">
            Booking reference (show it at the entrance)
            <span className="reference" data-testid="reference">
              {booking.id}
            </span>
          </div>
          <span className="status-badge status-badge-confirmed">Confirmed</span>
        </div>
      </div>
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
    <div className="outcome-card">
      <h1>This booking has ended</h1>
      <p role="alert">
        The time to pay ran out or no payment attempt was left, so your seats were released. If a payment went through
        at the last moment, the money is paid back to your card and you get an email.
      </p>
      <p>
        <Link to={`/events/${encodeURIComponent(booking.eventId)}`}>Choose seats again</Link>
      </p>
    </div>
  );
}

/** A confirmed booking that the customer cancelled. */
export function Cancelled({ booking }: { booking: Booking }) {
  return (
    <div className="outcome-card">
      <h1>This booking was cancelled</h1>
      <p role="status">
        If it was paid, the money is paid back to your card and you get an email when it is sent. The seats are free for
        other people again.
      </p>
      <p>
        <Link to={`/events/${encodeURIComponent(booking.eventId)}`}>Back to the event</Link>
      </p>
    </div>
  );
}
