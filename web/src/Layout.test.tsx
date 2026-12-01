import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import { SessionProvider } from './auth/SessionContext';
import { createSessionStore } from './auth/sessionStore';
import { answeredConsentResponse, fakeApi, token } from './test/fakeApi';

beforeEach(() => {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockImplementation((input: string) =>
      Promise.resolve(
        input.startsWith('/api/v1/location/consent')
          ? answeredConsentResponse()
          : new Response(JSON.stringify({ items: [], page: 0, size: 20, totalItems: 0 }), {
              status: 200,
              headers: { 'Content-Type': 'application/json' },
            }),
      ),
    ),
  );
});

afterEach(() => {
  vi.unstubAllGlobals();
});

function renderApp(signedIn: boolean, path = '/') {
  const api = fakeApi();
  if (signedIn) {
    api.refresh.mockResolvedValue(token('access-1'));
  }
  const store = createSessionStore(api);
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <SessionProvider store={store}>
          <App />
        </SessionProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('the main navigation', () => {
  it('has Events, My tickets and the account for a signed-in customer, and no organizer or admin links', async () => {
    renderApp(true);

    const nav = await screen.findByRole('navigation', { name: 'Main' });

    expect(nav).toHaveTextContent('Events');
    expect(nav).toHaveTextContent('My tickets');
    expect(screen.getByRole('link', { name: 'Ada Lovelace' })).toHaveAttribute('href', '/account');
    expect(screen.queryByRole('link', { name: 'My events' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Locations' })).not.toBeInTheDocument();
  });

  it('marks the page you are on', async () => {
    renderApp(true, '/bookings');

    const mine = await screen.findByRole('link', { name: 'My tickets' });

    expect(mine).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: 'Events' })).not.toHaveAttribute('aria-current');
  });

  it('is not shown to somebody who is signed out, who gets Sign in and Create account instead', async () => {
    renderApp(false);

    expect(await screen.findByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create account' })).toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Main' })).not.toBeInTheDocument();
  });

  it('keeps the icons out of the names of the links', async () => {
    renderApp(true);

    const events = await screen.findByRole('link', { name: 'Events' });

    expect(events.querySelector('svg')).toHaveAttribute('aria-hidden', 'true');
  });
});

describe('the page element', () => {
  it('is a new element for each path, so the page slides in again', async () => {
    renderApp(true);
    // The page element is built again when the session is restored, so look at it only once the person is signed in
    // and the location question has been answered.
    await screen.findByRole('navigation', { name: 'Main' });
    await waitFor(() => expect(document.querySelector('.page')).not.toBeNull());
    const first = document.querySelector('.page');

    fireEvent.click(screen.getByRole('link', { name: 'My tickets' }));
    await screen.findByRole('heading', { name: /tickets/i });
    const second = document.querySelector('.page');

    expect(second).not.toBeNull();
    expect(second).not.toBe(first);
  });
});
