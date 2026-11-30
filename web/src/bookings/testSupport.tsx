import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import type { ReactNode } from 'react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { vi } from 'vitest';
import { RequireAuth } from '../auth/RequireAuth';
import { SessionProvider } from '../auth/SessionContext';
import { createSessionStore } from '../auth/sessionStore';
import { fakeApi, token } from '../test/fakeApi';

export const EVENT = {
  id: 'event-1',
  title: 'Spring Concert',
  startsAt: '2026-12-01T18:00:00Z',
  venueName: 'Main Hall',
  city: 'Tashkent',
  venueLatitude: null,
  venueLongitude: null,
  distanceKm: null,
};

export const booking = (status: string, id = 'booking-1') => ({
  id,
  eventId: 'event-1',
  status,
  currency: 'UZS',
  totalMinor: 40000000,
  expiresAt: '2026-11-24T10:10:00Z',
  serverTime: '2026-11-24T10:00:00Z',
  seats: [
    { seatId: 's1', section: 'Stalls', row: 'A', number: 1, tier: 'Standard', priceMinor: 20000000 },
    { seatId: 's2', section: 'Stalls', row: 'A', number: 2, tier: 'Standard', priceMinor: 20000000 },
  ],
});

export function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': status >= 400 ? 'application/problem+json' : 'application/json' },
  });
}
export const problem = (status: number, code: string) => json(status, { type: 'about:blank', title: code, status, code });

/** Stubs fetch with a handler for the Booking API; the Catalog answer for event-1 is built in. */
export function stubFetch(handler: (url: string, init?: RequestInit) => Response | Promise<Response>) {
  const mock = vi.fn().mockImplementation((input: string, init?: RequestInit) => {
    if (input === '/api/v1/events/event-1') return Promise.resolve(json(200, EVENT));
    return Promise.resolve(handler(input, init));
  });
  vi.stubGlobal('fetch', mock);
  return mock;
}

/** Renders a page of the app at its route, for a signed-in customer. */
export function renderAt(path: string, route: string, page: ReactNode) {
  const api = fakeApi();
  api.refresh.mockResolvedValue(token('access-1'));
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const view = render(
    <MemoryRouter initialEntries={[path]}>
      <SessionProvider store={createSessionStore(api)}>
        <QueryClientProvider client={client}>
          <Routes>
            <Route path={route} element={<RequireAuth>{page}</RequireAuth>} />
          </Routes>
        </QueryClientProvider>
      </SessionProvider>
    </MemoryRouter>,
  );
  return { ...view, client };
}
