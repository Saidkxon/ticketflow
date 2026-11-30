import { fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { BookingPage } from './BookingPage';
import { booking, json, problem, renderAt, stubFetch } from './testSupport';

afterEach(() => vi.unstubAllGlobals());

function renderBooking() {
  return renderAt('/bookings/booking-1', 'bookings/:bookingId', <BookingPage />);
}

/** What Booking answers for booking-1; each test sets what it needs. */
const server = {
  read: (): Response => json(200, booking('CONFIRMED')),
  cancel: (): Response | Promise<Response> => json(200, booking('CANCELLED')),
};
function serve() {
  server.read = () => json(200, booking('CONFIRMED'));
  server.cancel = () => json(200, booking('CANCELLED'));
  return stubFetch((url, init) => {
    if (url.endsWith('/cancel') && init?.method === 'POST') return server.cancel() as Response;
    return server.read();
  });
}
const cancelCalls = (mock: ReturnType<typeof serve>) => mock.mock.calls.filter(([url]) => String(url).endsWith('/cancel'));

describe('one booking', () => {
  it('shows a confirmed booking: the event, the reference, the seats and the total', async () => {
    serve();
    renderBooking();

    expect(await screen.findByTestId('reference')).toHaveTextContent('booking-1');
    expect(screen.getByTestId('status')).toHaveTextContent('Confirmed');
    expect(screen.getByText(/show it at the entrance/)).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('link', { name: 'Spring Concert' })).toBeInTheDocument());
    expect(screen.getByText(/Main Hall, Tashkent/)).toBeInTheDocument();
    expect(screen.getByText(/Stalls, row A, seat 2 \(Standard\)/)).toBeInTheDocument();
    expect(screen.getByTestId('total')).toHaveTextContent('400,000 UZS');
    expect(screen.getByRole('link', { name: '← My tickets' })).toHaveAttribute('href', '/bookings');
  });

  it('asks before cancelling, and the safe answer has the focus', async () => {
    const mock = serve();
    renderBooking();
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }));

    expect(screen.getByRole('heading', { name: 'Cancel this booking?' })).toBeInTheDocument();
    expect(screen.getByText(/the whole amount \(400,000 UZS\) is paid back/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Keep my booking' })).toHaveFocus();
    expect(cancelCalls(mock)).toHaveLength(0);

    fireEvent.click(screen.getByRole('button', { name: 'Keep my booking' }));
    expect(screen.getByRole('button', { name: 'Cancel booking' })).toBeInTheDocument();
    expect(cancelCalls(mock)).toHaveLength(0);
  });

  it('cancels after the confirmation and shows the cancelled booking', async () => {
    const mock = serve();
    renderBooking();
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }));
    fireEvent.click(screen.getByRole('button', { name: 'Yes, cancel the booking' }));

    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('Cancelled'));
    expect(cancelCalls(mock)).toHaveLength(1);
    expect(cancelCalls(mock)[0][1].method).toBe('POST');
    expect(screen.getByText(/the money is paid back to your card/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /cancel/i })).not.toBeInTheDocument();
  });

  it('makes the list of bookings read again after a cancellation', async () => {
    serve();
    const { client } = renderBooking();
    const invalidate = vi.spyOn(client, 'invalidateQueries');
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }));
    fireEvent.click(screen.getByRole('button', { name: 'Yes, cancel the booking' }));

    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('Cancelled'));
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['myBookings'] });
  });

  it('sends one cancellation for a double click', async () => {
    const mock = serve();
    server.cancel = () => new Promise<Response>(() => undefined) as unknown as Response;
    renderBooking();
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }));
    const yes = screen.getByRole('button', { name: 'Yes, cancel the booking' });
    fireEvent.click(yes);
    fireEvent.click(yes);

    await waitFor(() => expect(screen.getByRole('button', { name: 'Cancelling…' })).toBeDisabled());
    expect(cancelCalls(mock)).toHaveLength(1);
  });

  it('keeps the booking and says so when cancelling fails, and the customer can try again', async () => {
    serve();
    renderBooking();
    server.cancel = () => problem(500, 'INTERNAL_ERROR');
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }));
    fireEvent.click(screen.getByRole('button', { name: 'Yes, cancel the booking' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('could not be cancelled');
    expect(screen.getByTestId('status')).toHaveTextContent('Confirmed');

    server.cancel = () => json(200, booking('CANCELLED'));
    fireEvent.click(screen.getByRole('button', { name: 'Yes, cancel the booking' }));
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('Cancelled'));
  });

  it('shows what the booking is now when the server says it is not a paid booking', async () => {
    serve();
    renderBooking();
    server.cancel = () => problem(409, 'BOOKING_NOT_CONFIRMED');
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }));
    server.read = () => json(200, booking('EXPIRED'));
    fireEvent.click(screen.getByRole('button', { name: 'Yes, cancel the booking' }));

    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('Expired'));
    expect(screen.queryByRole('button', { name: /cancel/i })).not.toBeInTheDocument();
  });

  it('leads a booking that waits for payment to the checkout page', async () => {
    serve();
    server.read = () => json(200, booking('HELD'));
    renderBooking();

    expect(await screen.findByRole('link', { name: 'Continue to payment' })).toHaveAttribute('href', '/bookings/booking-1/checkout');
    expect(screen.queryByRole('button', { name: /cancel/i })).not.toBeInTheDocument();
  });

  it('leads a running payment to the checkout page', async () => {
    serve();
    server.read = () => json(200, booking('PAYMENT_PENDING'));
    renderBooking();

    expect(await screen.findByRole('link', { name: 'See your payment' })).toHaveAttribute('href', '/bookings/booking-1/checkout');
  });

  it('explains an expired booking', async () => {
    serve();
    server.read = () => json(200, booking('EXPIRED'));
    renderBooking();

    expect(await screen.findByText(/The time to pay ran out/)).toBeInTheDocument();
  });

  it('shows a page for a booking that is not found', async () => {
    serve();
    server.read = () => problem(404, 'NOT_FOUND');
    renderBooking();

    expect(await screen.findByRole('heading', { name: 'Booking not found' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'My tickets' })).toHaveAttribute('href', '/bookings');
  });
});
