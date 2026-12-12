import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback } from 'react';
import { Link, useParams } from 'react-router';
import { getBooking, type Booking } from '../api/booking';
import { ApiError } from '../api/problem';
import { useSessionStore } from '../auth/SessionContext';
import { BookingSummary } from '../checkout/BookingSummary';
import { CancelBooking } from './CancelBooking';
import { EventLabel } from './EventLabel';
import { isOpen, statusLabel, statusVariant } from './status';

/** One booking of the signed-in customer: its status, event, seats and, for a paid one, the way to cancel (FR-16). */
export function BookingPage() {
  const { bookingId = '' } = useParams();
  return <BookingView key={bookingId} bookingId={bookingId} />;
}

function BookingView({ bookingId }: { bookingId: string }) {
  const store = useSessionStore();
  const client = useQueryClient();
  const fetcher = useCallback((input: string, init?: RequestInit) => store.authorizedFetch(input, init), [store]);
  const key = ['bookingDetail', bookingId];
  const booking = useQuery({
    queryKey: key,
    queryFn: ({ signal }) => getBooking(fetcher, bookingId, signal),
    gcTime: 0,
  });

  const changed = useCallback(
    (next: Booking | null) => {
      // The list of bookings shows the new status the next time it is opened.
      void client.invalidateQueries({ queryKey: ['myBookings'] });
      if (next) {
        client.setQueryData(key, next);
      } else {
        void client.invalidateQueries({ queryKey: key });
      }
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps -- key is rebuilt from bookingId on every render
    [client, bookingId],
  );

  if (booking.isPending) {
    return <p role="status">Loading your booking…</p>;
  }
  if (booking.isError) {
    const notFound = booking.error instanceof ApiError && (booking.error.status === 404 || booking.error.status === 400);
    return notFound ? (
      <>
        <h1>Booking not found</h1>
        <p>This booking does not exist or is not yours.</p>
        <p>
          <Link to="/bookings">My tickets</Link>
        </p>
      </>
    ) : (
      <div role="alert">
        <p>Your booking could not be loaded. Nothing was changed.</p>
        <button type="button" onClick={() => void booking.refetch()}>
          Try again
        </button>
      </div>
    );
  }

  const data = booking.data;
  return (
    <>
      <p>
        <Link to="/bookings">← My tickets</Link>
      </p>
      <h1>Booking</h1>
      <p>
        <EventLabel eventId={data.eventId} detail />
      </p>
      <div className="ticket-card">
        <div className="ticket-card-top">
          <p>
            Status:{' '}
            <strong data-testid="status" className={`status-badge status-badge-${statusVariant(data.status)}`}>
              {statusLabel(data.status)}
            </strong>
          </p>
        </div>
        <div className="ticket-card-stub">
          <div className="ticket-card-reference">
            Booking reference{data.status === 'CONFIRMED' && ' (show it at the entrance)'}
            <span className="reference" data-testid="reference">
              {data.id}
            </span>
          </div>
        </div>
      </div>
      <BookingSummary booking={data} />
      <StatusActions booking={data} fetcher={fetcher} onChanged={changed} />
    </>
  );
}

function StatusActions({
  booking,
  fetcher,
  onChanged,
}: {
  booking: Booking;
  fetcher: (input: string, init?: RequestInit) => Promise<Response>;
  onChanged: (booking: Booking | null) => void;
}) {
  if (booking.status === 'CONFIRMED') {
    return <CancelBooking booking={booking} fetcher={fetcher} onChanged={onChanged} />;
  }
  if (isOpen(booking.status)) {
    return (
      <p>
        <Link className="button-link" to={`/bookings/${encodeURIComponent(booking.id)}/checkout`}>
          {booking.status === 'HELD' ? 'Continue to payment' : 'See your payment'}
        </Link>
      </p>
    );
  }
  if (booking.status === 'CANCELLED') {
    return (
      <p role="status">
        This booking was cancelled. If it was paid, the money is paid back to your card and you get an email when it is
        sent. The seats are free for other people again.
      </p>
    );
  }
  return (
    <p role="status">
      The time to pay ran out, so the seats were released. If a payment went through at the last moment, the money is paid
      back to your card and you get an email.
    </p>
  );
}
