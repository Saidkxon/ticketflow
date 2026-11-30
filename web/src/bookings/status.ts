import type { Booking } from '../api/booking';

/** What a status is called for the customer. The API names are for programs (ADR-0009). */
export function statusLabel(status: Booking['status']): string {
  switch (status) {
    case 'HELD':
      return 'Waiting for payment';
    case 'PAYMENT_PENDING':
      return 'Payment is being processed';
    case 'CONFIRMED':
      return 'Confirmed';
    case 'EXPIRED':
      return 'Expired';
    case 'CANCELLED':
      return 'Cancelled';
  }
}

/** The booking still needs the customer at the checkout page (pay, or watch the payment). */
export function isOpen(status: Booking['status']): boolean {
  return status === 'HELD' || status === 'PAYMENT_PENDING';
}
