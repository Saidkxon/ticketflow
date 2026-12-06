import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { formatMoney } from '../money';
import { formatCountdown, type ActiveHold } from './holdClock';
import { useRemaining } from './useRemaining';

interface Props {
  hold: ActiveHold;
  busy: boolean;
  onRelease: () => void;
  onExpired: () => void;
}

/**
 * The seats the customer holds, the time left, the way to pay and the way to give them back (FR-15). While a payment
 * runs (PAYMENT_PENDING) the seats cannot be released: the checkout page shows how the payment ends.
 */
export function HoldPanel({ hold, busy, onRelease, onExpired }: Props) {
  const expiredFor = useRef<string | null>(null);
  const left = useRemaining(hold);
  const { booking } = hold;
  const paying = booking.status === 'PAYMENT_PENDING';
  const checkoutPath = `/bookings/${encodeURIComponent(booking.id)}/checkout`;

  // The bar shows the same time left as the clock, as a share of what it started at (captured once per booking,
  // from the first reading, so a re-render never resets it). It is decoration: role=timer above already announces
  // the number to assistive tech, so the bar itself stays aria-hidden. Resetting state when a prop changes, by
  // comparing during render, is the pattern React itself recommends over an effect for this (no extra render).
  const [seenBookingId, setSeenBookingId] = useState(booking.id);
  const [totalMs, setTotalMs] = useState(() => Math.max(left, 1));
  if (booking.id !== seenBookingId) {
    setSeenBookingId(booking.id);
    setTotalMs(Math.max(left, 1));
  }
  const low = left > 0 && left <= 60_000 && !paying;
  const percentLeft = Math.max(0, Math.min(100, (left / totalMs) * 100));

  useEffect(() => {
    // A running payment may still end well after the deadline (ADR-0006, rule R6): the checkout page decides then.
    if (left <= 0 && !paying && expiredFor.current !== booking.id) {
      expiredFor.current = booking.id;
      onExpired();
    }
  }, [left, paying, booking.id, onExpired]);

  return (
    <section aria-labelledby="hold-heading" className="selection hold">
      <h2 id="hold-heading">{paying ? 'Your payment is being processed' : 'Your seats are held'}</h2>
      <p>
        Time left: <strong role="timer" data-testid="countdown">{formatCountdown(left)}</strong>
      </p>
      <div className="hold-timer" aria-hidden="true">
        <div className="hold-timer-track">
          <div
            className={low ? 'hold-timer-fill hold-timer-fill-low' : 'hold-timer-fill'}
            style={{ width: `${percentLeft}%` }}
          />
        </div>
      </div>
      {left <= 60_000 && left > 0 && !paying && <p role="status">Less than a minute left.</p>}
      <ul>
        {booking.seats.map((seat) => (
          <li key={seat.seatId}>
            {seat.section}, row {seat.row}, seat {seat.number} — {formatMoney(seat.priceMinor, booking.currency)}
          </li>
        ))}
      </ul>
      <p>
        <strong>
          Total: <span data-testid="total">{formatMoney(booking.totalMinor, booking.currency)}</span>
        </strong>
      </p>
      <p>
        <Link className="button-link" to={checkoutPath}>
          {paying ? 'See your payment' : 'Continue to payment'}
        </Link>
      </p>
      {!paying && (
        <button type="button" onClick={onRelease} disabled={busy}>
          {busy ? 'Releasing…' : 'Release seats'}
        </button>
      )}
    </section>
  );
}
