import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useCallback, useState } from 'react';
import { Link } from 'react-router';
import { listMyBookings, type Booking } from '../api/booking';
import { useSessionStore } from '../auth/SessionContext';
import { formatMoney } from '../money';
import { EventLabel } from './EventLabel';
import { statusLabel, statusVariant } from './status';

const PAGE_SIZE = 20;

/** The booking history of the signed-in customer, newest first (FR-16). */
export function MyTicketsPage() {
  const store = useSessionStore();
  const fetcher = useCallback((input: string, init?: RequestInit) => store.authorizedFetch(input, init), [store]);
  const [page, setPage] = useState(0);
  const bookings = useQuery({
    queryKey: ['myBookings', page],
    queryFn: ({ signal }) => listMyBookings(fetcher, page, PAGE_SIZE, signal),
    placeholderData: keepPreviousData,
  });

  if (bookings.isPending) {
    return <p role="status">Loading your bookings…</p>;
  }
  if (bookings.isError) {
    return (
      <div role="alert">
        <p>Your bookings could not be loaded. Nothing was changed.</p>
        <button type="button" onClick={() => void bookings.refetch()}>
          Try again
        </button>
      </div>
    );
  }

  const { items, totalItems } = bookings.data;
  const lastPage = Math.max(0, Math.ceil(totalItems / PAGE_SIZE) - 1);
  return (
    <>
      <h1>My tickets</h1>
      {items.length === 0 ? (
        <p>
          You have no bookings yet. <Link to="/">Find an event</Link>
        </p>
      ) : (
        <ul className="booking-list" aria-label="Your bookings">
          {items.map((booking) => (
            <BookingRow key={booking.id} booking={booking} />
          ))}
        </ul>
      )}
      {totalItems > PAGE_SIZE && (
        <nav aria-label="Pages of bookings">
          <button type="button" onClick={() => setPage(page - 1)} disabled={page === 0}>
            Newer
          </button>{' '}
          <span>
            Page {page + 1} of {lastPage + 1}
          </span>{' '}
          <button type="button" onClick={() => setPage(page + 1)} disabled={page >= lastPage}>
            Older
          </button>
        </nav>
      )}
    </>
  );
}

function BookingRow({ booking }: { booking: Booking }) {
  const seats = booking.seats.length === 1 ? '1 seat' : `${booking.seats.length} seats`;
  return (
    <li>
      <p>
        <strong>
          <EventLabel eventId={booking.eventId} />
        </strong>
      </p>
      <p className="booking-list-meta">
        <span data-testid="status" className={`status-badge status-badge-${statusVariant(booking.status)}`}>
          {statusLabel(booking.status)}
        </span>
        <span>
          {seats} · {formatMoney(booking.totalMinor, booking.currency)}
        </span>
      </p>
      <p>
        <Link to={`/bookings/${encodeURIComponent(booking.id)}`}>Details</Link>
      </p>
    </li>
  );
}
