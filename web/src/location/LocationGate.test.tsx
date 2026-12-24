import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from '../App';
import type { LocationConsent } from '../api/location';
import { SessionProvider } from '../auth/SessionContext';
import { createSessionStore } from '../auth/sessionStore';
import { fakeApi, token } from '../test/fakeApi';

// The version number itself does not matter to these tests; only that GET and PUT agree on one.
const TEXT_VERSION = 2;

const NOT_ANSWERED: LocationConsent = { currentTextVersion: TEXT_VERSION, needsAnswer: true };
const FULL: LocationConsent = {
  level: 'FULL',
  textVersion: TEXT_VERSION,
  decidedAt: '2026-12-15T10:00:00Z',
  currentTextVersion: TEXT_VERSION,
  needsAnswer: false,
};

interface Call {
  url: string;
  method: string;
  body: unknown;
}

let calls: Call[];
let consent: LocationConsent;
let consentGetFails: boolean;
const originalGeolocation = Object.getOwnPropertyDescriptor(navigator, 'geolocation')!;

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

beforeEach(() => {
  calls = [];
  // Accepting the privacy policy at registration is the consent itself (ADR-0015, amended 2026-12-15), so an
  // account that exists already has FULL by the time any page renders.
  consent = FULL;
  consentGetFails = false;
  vi.stubGlobal(
    'fetch',
    vi.fn().mockImplementation((input: string, init?: RequestInit) => {
      const body = typeof init?.body === 'string' ? JSON.parse(init.body) : undefined;
      calls.push({ url: input, method: init?.method ?? 'GET', body });
      if (input === '/api/v1/location/consent') {
        return Promise.resolve(consentGetFails ? json(503, { code: 'UPSTREAM_UNAVAILABLE' }) : json(200, consent));
      }
      if (input === '/api/v1/location/positions') {
        return Promise.resolve(new Response(null, { status: 201 }));
      }
      return Promise.resolve(json(200, { items: [], page: 0, size: 20, totalItems: 0 }));
    }),
  );
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  Object.defineProperty(navigator, 'geolocation', originalGeolocation);
});

function renderApp(path = '/account') {
  const api = fakeApi();
  api.refresh.mockResolvedValue(token('access-1'));
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter initialEntries={[path]}>
        <SessionProvider store={createSessionStore(api)}>
          <App />
        </SessionProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

const positions = () => calls.filter((call) => call.url === '/api/v1/location/positions');

describe('location tracking never blocks the app (ADR-0015, amended 2026-12-14 and 2026-12-15)', () => {
  it('shows the page at once when consent needs answering again (a changed consent text)', async () => {
    consent = NOT_ANSWERED;
    renderApp();

    expect(await screen.findByRole('heading', { name: 'Your account' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Your location' })).not.toBeInTheDocument();
  });

  it('shows the page at once even when the consent setting fails to load', async () => {
    consentGetFails = true;
    renderApp();

    expect(await screen.findByRole('heading', { name: 'Your account' })).toBeInTheDocument();
  });

  it('shows the page at once even when the browser refuses location and tracking is on', async () => {
    consent = FULL;
    vi.spyOn(navigator.geolocation, 'getCurrentPosition').mockImplementation((_ok, error) =>
      error?.({ code: 1 } as GeolocationPositionError),
    );
    renderApp();

    expect(await screen.findByRole('heading', { name: 'Your account' })).toBeInTheDocument();
    expect(screen.queryByText(/Location access is required/)).not.toBeInTheDocument();
  });

  it('shows the page at once when the browser has no location support at all', async () => {
    consent = FULL;
    Reflect.deleteProperty(navigator, 'geolocation');
    renderApp();

    expect(await screen.findByRole('heading', { name: 'Your account' })).toBeInTheDocument();
  });
});

describe('sending positions', () => {
  function startWatching() {
    let report: PositionCallback = () => undefined;
    const watch = vi.spyOn(navigator.geolocation, 'watchPosition').mockImplementation((ok) => {
      report = ok;
      return 7;
    });
    return {
      watch,
      reading: (latitude: number, atMs: number) =>
        act(() => {
          report({ coords: { latitude, longitude: 69.2797, accuracy: 12 }, timestamp: atMs } as GeolocationPosition);
        }),
    };
  }

  it('sends the first reading, skips a near one, and sends one after 200 m and a minute', async () => {
    consent = FULL;
    const { watch, reading } = startWatching();
    renderApp();
    await screen.findByRole('heading', { name: 'Your account' });
    // Rendering the page does not wait for tracking: it starts in the background once consent has loaded.
    await waitFor(() => expect(watch).toHaveBeenCalled());

    reading(41.3111, 1_700_000_000_000);
    await waitFor(() => expect(positions()).toHaveLength(1));
    expect(positions()[0].method).toBe('POST');
    expect(positions()[0].body).toEqual({
      latitude: 41.3111,
      longitude: 69.2797,
      accuracyMeters: 12,
      recordedAt: new Date(1_700_000_000_000).toISOString(),
    });

    reading(41.3112, 1_700_000_010_000); // 11 m, 10 s later
    reading(41.3161, 1_700_000_030_000); // 556 m, but only 30 s later
    expect(positions()).toHaveLength(1);

    reading(41.3161, 1_700_000_070_000); // 556 m and 70 s later
    await waitFor(() => expect(positions()).toHaveLength(2));
  });

  it('sends nothing while consent needs answering again (a changed consent text)', async () => {
    consent = NOT_ANSWERED;
    const watch = vi.spyOn(navigator.geolocation, 'watchPosition');
    renderApp();
    await screen.findByRole('heading', { name: 'Your account' });

    expect(watch).not.toHaveBeenCalled();
    expect(positions()).toEqual([]);
  });
});
