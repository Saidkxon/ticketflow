import type { Booking } from '../api/booking';
import { formatMoney } from '../money';

/** The seats of a booking and what they cost. */
export function BookingSummary({ booking }: { booking: Booking }) {
  return (
    <>
      <ul>
        {booking.seats.map((seat) => (
          <li key={seat.seatId}>
            {seat.section}, row {seat.row}, seat {seat.number} ({seat.tier}) — {formatMoney(seat.priceMinor, booking.currency)}
          </li>
        ))}
      </ul>
      <p>
        <strong>
          Total: <span data-testid="total">{formatMoney(booking.totalMinor, booking.currency)}</span>
        </strong>
      </p>
    </>
  );
}
