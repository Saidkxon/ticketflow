import { useCallback, useEffect } from 'react';
import { Link, useParams } from 'react-router';
import { ApiError } from '../api/problem';
import { useSessionStore } from '../auth/SessionContext';
import { formatCountdown } from '../seatmap/holdClock';
import { HoldTimerBar } from '../seatmap/HoldTimerBar';
import { useRemaining } from '../seatmap/useRemaining';
import { BookingSummary } from './BookingSummary';
import { CardForm } from './CardForm';
import { useCheckout } from './useCheckout';
import { Cancelled, Confirmed, Ended } from './Outcomes';

/** The page where a hold is paid, and where the payment is followed to its end (FR-15, ADR-0011). Needs a signed-in user. */
export function CheckoutPage() {
  const { bookingId = '' } = useParams();
  // Another booking starts clean: its own query, its own attempt state.
  return <CheckoutView key={bookingId} bookingId={bookingId} />;
}

function CheckoutView({ bookingId }: { bookingId: string }) {
  const store = useSessionStore();
  const fetcher = useCallback((input: string, init?: RequestInit) => store.authorizedFetch(input, init), [store]);
  const checkout = useCheckout(bookingId, fetcher);

  if (checkout.loading) {
    return <p role="status">Loading your booking…</p>;
  }
  if (checkout.error || checkout.hold === null) {
    const notFound = checkout.error instanceof ApiError && (checkout.error.status === 404 || checkout.error.status === 400);
    return notFound ? (
      <>
        <h1>Booking not found</h1>
        <p>This booking does not exist or is not yours.</p>
        <p>
          <Link to="/">Back to the events</Link>
        </p>
      </>
    ) : (
      <div role="alert">
        <p>Your booking could not be loaded. Nothing was changed.</p>
        <button type="button" onClick={checkout.refresh}>
          Try again
        </button>
      </div>
    );
  }

  const { booking } = checkout.hold;
  switch (booking.status) {
    case 'CONFIRMED':
      return <Confirmed booking={booking} />;
    case 'CANCELLED':
      return <Cancelled booking={booking} />;
    case 'EXPIRED':
      return <Ended booking={booking} />;
    default:
      return <Payable checkout={checkout} />;
  }
}

/** HELD (pay now) and PAYMENT_PENDING (wait). The countdown runs through both, also in the grace time of a payment. */
function Payable({ checkout }: { checkout: ReturnType<typeof useCheckout> }) {
  const hold = checkout.hold!;
  const { booking } = hold;
  const left = useRemaining(hold);
  const processing = booking.status === 'PAYMENT_PENDING';
  const timeIsUp = !processing && left <= 0;
  const low = left > 0 && left <= 60_000 && !processing;
  const { refresh } = checkout;

  // The hold ran out while the page was open: ask the server once, it knows (it has released the seats by now).
  useEffect(() => {
    if (timeIsUp) {
      refresh();
    }
  }, [timeIsUp, refresh]);

  if (timeIsUp) {
    return <Ended booking={booking} />;
  }

  return (
    <>
      <p>
        <Link to={`/events/${encodeURIComponent(booking.eventId)}`}>← Back to the event</Link>
      </p>
      <h1>{processing ? 'Processing your payment' : 'Pay for your seats'}</h1>
      <p>
        {left > 0 ? 'Time left' : 'The time to pay is over'}: <strong role="timer" data-testid="countdown">{formatCountdown(left)}</strong>
      </p>
      <HoldTimerBar id={booking.id} left={left} low={low} />
      <BookingSummary booking={booking} />
      {processing ? (
        <>
          <p role="status">
            {left > 0
              ? 'Processing your payment… Please keep this page open. This usually takes a few seconds.'
              : 'Your payment is still being checked. Please keep this page open. If it succeeds, your booking is confirmed; if not, your seats are released.'}
          </p>
          {checkout.reconnecting && <p role="status">The connection is poor. Trying again…</p>}
        </>
      ) : (
        <>
          {checkout.declined && (
            <p role="alert">
              The payment did not go through, and nothing was charged. Your seats are still held: you can try again with
              another test card.
            </p>
          )}
          {checkout.message && <p role={checkout.message.kind}>{checkout.message.text}</p>}
          <CardForm
            totalMinor={booking.totalMinor}
            currency={booking.currency}
            busy={checkout.busy}
            onPay={(card) => void checkout.pay(card)}
          />
        </>
      )}
    </>
  );
}
