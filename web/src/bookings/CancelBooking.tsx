import { useEffect, useRef, useState } from 'react';
import { cancelBooking, type Booking, type Fetcher } from '../api/booking';
import { ApiError } from '../api/problem';
import { formatMoney } from '../money';
import { cancelErrorMessage } from './messages';

interface Props {
  booking: Booking;
  fetcher: Fetcher;
  /** The booking is cancelled now (or the server says it is not a paid booking): show the new state. */
  onChanged: (booking: Booking | null) => void;
}

/** Cancel a confirmed booking, with a step in between so a click by mistake costs nothing (FR-9, FR-16). */
export function CancelBooking({ booking, fetcher, onChanged }: Props) {
  const [asking, setAsking] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const keep = useRef<HTMLButtonElement>(null);
  const working = useRef(false);

  // The safe answer gets the focus when the question opens.
  useEffect(() => {
    if (asking) {
      keep.current?.focus();
    }
  }, [asking]);

  async function confirm() {
    if (working.current) {
      return;
    }
    working.current = true;
    setBusy(true);
    setError(null);
    try {
      onChanged(await cancelBooking(fetcher, booking.id));
    } catch (failure) {
      if (failure instanceof ApiError && failure.code === 'BOOKING_NOT_CONFIRMED') {
        // Not paid (any more): the page reads the booking again and shows what it is now.
        onChanged(null);
      }
      setError(cancelErrorMessage(failure));
    } finally {
      working.current = false;
      setBusy(false);
    }
  }

  if (!asking) {
    return (
      <>
        {error && <p role="alert">{error}</p>}
        <button type="button" onClick={() => setAsking(true)}>
          Cancel booking
        </button>
      </>
    );
  }
  return (
    <section aria-labelledby="cancel-heading" className="selection">
      <h2 id="cancel-heading">Cancel this booking?</h2>
      <p>
        The seats are given up and the whole amount ({formatMoney(booking.totalMinor, booking.currency)}) is paid back to
        your card. We email you when the money is sent.
      </p>
      {error && <p role="alert">{error}</p>}
      <button type="button" onClick={() => void confirm()} disabled={busy}>
        {busy ? 'Cancelling…' : 'Yes, cancel the booking'}
      </button>{' '}
      <button type="button" ref={keep} onClick={() => setAsking(false)} disabled={busy}>
        Keep my booking
      </button>
    </section>
  );
}
