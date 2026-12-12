import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { RequireAuth } from '../auth/RequireAuth';
import { SessionProvider } from '../auth/SessionContext';
import { createSessionStore } from '../auth/sessionStore';
import { fakeApi, token } from '../test/fakeApi';
import { CheckoutPage } from './CheckoutPage';

const SEATS = [
  { seatId: 's1', section: 'Stalls', row: 'A', number: 1, tier: 'Standard', priceMinor: 20000000 },
  { seatId: 's2', section: 'Stalls', row: 'A', number: 2, tier: 'Standard', priceMinor: 20000000 },
];
/** The moment the test began (fake time): a hold ends at T0 plus its length, and the server clock is the fake clock. */
let T0 = 0;
const booking = (status: string, endsAfterMs = 600_000) => ({
  id: 'booking-1',
  eventId: 'event-1',
  status,
  currency: 'UZS',
  totalMinor: 40000000,
  expiresAt: new Date(T0 + endsAfterMs).toISOString(),
  serverTime: new Date(Date.now()).toISOString(),
  seats: SEATS,
});

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': status >= 400 ? 'application/problem+json' : 'application/json' },
  });
}
const problem = (status: number, code: string) => json(status, { type: 'about:blank', title: code, status, code });

/** What Booking answers; every test sets what it needs. */
const server = {
  read: (): Response | Promise<Response> => json(200, booking('HELD')),
  pay: (): Response | Promise<Response> => json(202, booking('PAYMENT_PENDING')),
};
let fetchMock: ReturnType<typeof vi.fn>;
const reads = () => fetchMock.mock.calls.filter(([url, init]) => url === '/api/v1/bookings/booking-1' && !init?.method).length;
const payCalls = () => fetchMock.mock.calls.filter(([url]) => String(url).endsWith('/pay'));

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date', 'performance'] });
  T0 = Date.now();
  server.read = () => json(200, booking('HELD'));
  server.pay = () => json(202, booking('PAYMENT_PENDING'));
  fetchMock = vi.fn().mockImplementation((input: string, init?: RequestInit) => {
    if (input.endsWith('/pay') && init?.method === 'POST') return Promise.resolve(server.pay());
    // The confirmed ticket shows the event's title and venue (EventLabel), fetched from Catalog.
    if (input === '/api/v1/events/event-1') {
      return Promise.resolve(
        json(200, {
          id: 'event-1',
          title: 'Spring Concert',
          startsAt: '2026-12-01T18:00:00Z',
          venueName: 'Main Hall',
          city: 'Tashkent',
          venueLatitude: null,
          venueLongitude: null,
          distanceKm: null,
        }),
      );
    }
    return Promise.resolve(server.read());
  });
  vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

async function settle(ms = 0) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

async function renderPage() {
  const api = fakeApi();
  api.refresh.mockResolvedValue(token('access-1'));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <MemoryRouter initialEntries={['/bookings/booking-1/checkout']}>
      <SessionProvider store={createSessionStore(api)}>
        <QueryClientProvider client={client}>
          <Routes>
            <Route
              path="bookings/:bookingId/checkout"
              element={
                <RequireAuth>
                  <CheckoutPage />
                </RequireAuth>
              }
            />
          </Routes>
        </QueryClientProvider>
      </SessionProvider>
    </MemoryRouter>,
  );
  await settle(10);
}

async function pay() {
  fireEvent.click(screen.getByRole('button', { name: /^Pay / }));
  await settle(10);
}

describe('paying a hold', () => {
  it('shows the seats, the time left and the test cards, and sends the chosen test card', async () => {
    await renderPage();

    expect(screen.getByRole('heading', { name: 'Pay for your seats' })).toBeInTheDocument();
    expect(screen.getByTestId('countdown')).toHaveTextContent('10:00');
    expect(screen.getByText(/Stalls, row A, seat 1 \(Standard\)/)).toBeInTheDocument();
    expect(screen.getByTestId('total')).toHaveTextContent('400,000 UZS');
    expect(screen.getAllByRole('radio')).toHaveLength(4);
    expect(screen.getByRole('radio', { name: /Success/ })).toBeChecked();
    expect(screen.getByText(/No real card is used/)).toBeInTheDocument();
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('radio', { name: /Declined/ }));
    await pay();

    expect(payCalls()).toHaveLength(1);
    expect(JSON.parse(payCalls()[0][1].body)).toEqual({ testCard: '4000000000000002' });
  });

  it('shows processing, never success before the server says CONFIRMED, then the reference', async () => {
    await renderPage();
    await pay();

    expect(screen.getByRole('heading', { name: 'Processing your payment' })).toBeInTheDocument();
    expect(screen.getByText(/Processing your payment…/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Pay / })).not.toBeInTheDocument();

    server.read = () => json(200, booking('PAYMENT_PENDING'));
    await settle(2_100);
    expect(screen.queryByText('Your booking is confirmed')).not.toBeInTheDocument();
    expect(screen.getByText(/Processing your payment…/)).toBeInTheDocument();

    server.read = () => json(200, booking('CONFIRMED'));
    await settle(2_600);
    expect(screen.getByRole('heading', { name: 'Your booking is confirmed' })).toBeInTheDocument();
    expect(screen.getByTestId('reference')).toHaveTextContent('booking-1');
    expect(screen.getByText(/Stalls, row A, seat 2/)).toBeInTheDocument();

    const readsAfter = reads();
    await settle(20_000);
    expect(reads()).toBe(readsAfter);
  });

  it('asks again after 2 seconds, then a little later each time', async () => {
    await renderPage();
    server.read = () => json(200, booking('PAYMENT_PENDING'));
    await pay();
    const start = reads();

    await settle(1_900);
    expect(reads()).toBe(start);
    await settle(200);
    expect(reads()).toBe(start + 1);
    // The next question comes 2.5 seconds after the last one (at 4.5 seconds in all), not after 2.
    await settle(2_200);
    expect(reads()).toBe(start + 1);
    await settle(300);
    expect(reads()).toBe(start + 2);
  });

  it('keeps asking and shows no failure when a read fails during the payment', async () => {
    await renderPage();
    server.read = () => json(200, booking('PAYMENT_PENDING'));
    await pay();

    server.read = () => Promise.reject(new TypeError('network down'));
    await settle(2_100);
    expect(screen.getByText('The connection is poor. Trying again…')).toBeInTheDocument();
    expect(screen.getByText(/Processing your payment…/)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();

    server.read = () => json(200, booking('CONFIRMED'));
    await settle(3_000);
    expect(screen.getByRole('heading', { name: 'Your booking is confirmed' })).toBeInTheDocument();
  });

  it('says that the payment did not go through when the hold returns, and lets the customer pay again', async () => {
    await renderPage();
    await pay();

    server.read = () => json(200, booking('HELD'));
    await settle(2_100);

    expect(screen.getByRole('alert')).toHaveTextContent('The payment did not go through, and nothing was charged');
    expect(screen.getByRole('heading', { name: 'Pay for your seats' })).toBeInTheDocument();
    const before = reads();
    await settle(15_000);
    expect(reads()).toBe(before);

    fireEvent.click(screen.getByRole('radio', { name: /Reported twice/ }));
    await pay();
    expect(payCalls()).toHaveLength(2);
    expect(JSON.parse(payCalls()[1][1].body)).toEqual({ testCard: '4000000000000077' });
    expect(screen.getByRole('heading', { name: 'Processing your payment' })).toBeInTheDocument();
  });

  it('keeps counting through the grace time of a payment and still waits for the answer', async () => {
    server.read = () => json(200, booking('HELD', 30_000));
    await renderPage();
    server.pay = () => json(202, booking('PAYMENT_PENDING', 120_000));
    server.read = () => json(200, booking('PAYMENT_PENDING', 120_000));
    await pay();

    expect(screen.getByTestId('countdown')).toHaveTextContent('2:00');
    await settle(121_000);
    expect(screen.getByText('The time to pay is over', { exact: false })).toBeInTheDocument();
    expect(screen.getByText(/Your payment is still being checked/)).toBeInTheDocument();
    expect(screen.queryByText('This booking has ended')).not.toBeInTheDocument();

    server.read = () => json(200, booking('CONFIRMED'));
    await settle(5_100);
    expect(screen.getByRole('heading', { name: 'Your booking is confirmed' })).toBeInTheDocument();
  });

  it('ends the page when the hold runs out before a payment was started', async () => {
    server.read = () => json(200, booking('HELD', 3_000));
    await renderPage();
    server.read = () => json(200, booking('EXPIRED', 3_000));

    await settle(3_600);

    expect(screen.getByRole('heading', { name: 'This booking has ended' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Choose seats again' })).toHaveAttribute('href', '/events/event-1');
  });
});

describe('a refused payment', () => {
  it('tells that nothing was charged when the payment service is not available, and keeps the form', async () => {
    await renderPage();
    server.pay = () => problem(503, 'PAYMENT_UNAVAILABLE');

    await pay();

    expect(screen.getByRole('alert')).toHaveTextContent('Nothing was charged');
    expect(screen.getByRole('button', { name: /^Pay / })).toBeEnabled();
  });

  it('follows a payment that is already running (a second tab, a double click)', async () => {
    await renderPage();
    server.pay = () => problem(409, 'PAYMENT_IN_PROGRESS');
    server.read = () => json(200, booking('PAYMENT_PENDING'));

    await pay();

    expect(screen.getByRole('heading', { name: 'Processing your payment' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('shows what the booking is now when it ended meanwhile', async () => {
    await renderPage();
    server.pay = () => problem(409, 'BOOKING_NOT_ACTIVE');
    server.read = () => json(200, booking('EXPIRED'));

    await pay();

    expect(screen.getByRole('heading', { name: 'This booking has ended' })).toBeInTheDocument();
  });

  it('sends one payment for a double click', async () => {
    await renderPage();
    server.pay = () => new Promise(() => undefined);

    const button = screen.getByRole('button', { name: /^Pay / });
    fireEvent.click(button);
    fireEvent.click(button);
    await settle(10);

    expect(payCalls()).toHaveLength(1);
    expect(screen.getByRole('button', { name: 'Starting the payment…' })).toBeDisabled();
  });
});

describe('the other states of a booking', () => {
  it('shows a confirmed booking with its reference', async () => {
    server.read = () => json(200, booking('CONFIRMED'));
    await renderPage();

    expect(screen.getByRole('heading', { name: 'Your booking is confirmed' })).toBeInTheDocument();
    expect(screen.getByText(/sending a confirmation to your email/)).toBeInTheDocument();
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
  });

  it('shows an expired booking and the way back to the event', async () => {
    server.read = () => json(200, booking('EXPIRED'));
    await renderPage();

    expect(screen.getByRole('heading', { name: 'This booking has ended' })).toBeInTheDocument();
    expect(screen.getByText(/the money is paid back to your card/)).toBeInTheDocument();
  });

  it('shows a cancelled booking', async () => {
    server.read = () => json(200, booking('CANCELLED'));
    await renderPage();

    expect(screen.getByRole('heading', { name: 'This booking was cancelled' })).toBeInTheDocument();
  });

  it('shows a page for a booking that is not found', async () => {
    server.read = () => problem(404, 'NOT_FOUND');
    await renderPage();

    expect(screen.getByRole('heading', { name: 'Booking not found' })).toBeInTheDocument();
  });

  it('offers to try again when the booking cannot be loaded', async () => {
    server.read = () => problem(503, 'UPSTREAM_UNAVAILABLE');
    await renderPage();

    expect(screen.getByRole('alert')).toHaveTextContent('could not be loaded');
    server.read = () => json(200, booking('HELD'));
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await settle(10);

    expect(screen.getByRole('heading', { name: 'Pay for your seats' })).toBeInTheDocument();
  });
});
