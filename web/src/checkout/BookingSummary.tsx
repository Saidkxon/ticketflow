import type { Booking } from '../api/booking';
import { formatMoney } from '../money';

/** The seats of a booking and what they cost. */
export function BookingSummary({ booking }: { booking: Booking }) {
  return (
    <div className="booking-summary">
      <ul>
        {booking.seats.map((seat) => (
          <li key={seat.seatId}>
            <span>
              {seat.section}, row {seat.row}, seat {seat.number} ({seat.tier})
            </span>
            <span>{formatMoney(seat.priceMinor, booking.currency)}</span>
          </li>
        ))}
      </ul>
      <p className="booking-summary-total">
        <strong>Total</strong>
        <strong data-testid="total">{formatMoney(booking.totalMinor, booking.currency)}</strong>
      </p>
    </div>
  );
}
