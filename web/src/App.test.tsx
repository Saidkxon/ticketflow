import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import { ApiError } from './api/problem';
import { SessionProvider } from './auth/SessionContext';
import { createSessionStore } from './auth/sessionStore';
import { ADA, answeredConsentResponse, fakeApi, token, type FakeApi } from './test/fakeApi';

beforeEach(() => {
  // The home page lists events; an empty list is enough here.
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

function renderApp(api: FakeApi, path = '/') {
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
  return store;
}

function type(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

function signInForm(email = 'ada@example.com', password = 'a long password') {
  type('Email', email);
  type('Password', password);
  fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
}

describe('the header', () => {
  it('offers sign in and registration to a visitor', async () => {
    renderApp(fakeApi());

    expect(await screen.findByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create account' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Sign out' })).not.toBeInTheDocument();
  });

  it('shows the name and a sign out button after the session is restored from the cookie', async () => {
    const api = fakeApi();
    api.refresh.mockResolvedValue(token('access-1'));

    renderApp(api);

    expect(await screen.findByRole('link', { name: 'Ada Lovelace' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
  });

  it('signs out', async () => {
    const api = fakeApi();
    api.refresh.mockResolvedValue(token('access-1'));
    renderApp(api);

    fireEvent.click(await screen.findByRole('button', { name: 'Sign out' }));

    expect(await screen.findByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    expect(api.logout).toHaveBeenCalledTimes(1);
  });
});

describe('the sign in page', () => {
  it('signs in and goes to the home page', async () => {
    const api = fakeApi();
    renderApp(api, '/login');

    await screen.findByRole('heading', { name: 'Sign in' });
    signInForm();

    expect(await screen.findByRole('heading', { name: 'Upcoming events' })).toBeInTheDocument();
    expect(api.login).toHaveBeenCalledWith({ email: 'ada@example.com', password: 'a long password' });
  });

  it('says plainly when the email or password is not right, without a reference', async () => {
    const api = fakeApi();
    api.login.mockRejectedValue(new ApiError(401, 'INVALID_CREDENTIALS', 'ref-123'));
    renderApp(api, '/login');

    await screen.findByRole('heading', { name: 'Sign in' });
    signInForm();

    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is not right.');
    expect(screen.queryByText(/Reference:/)).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('shows the reference when something unexpected went wrong', async () => {
    const api = fakeApi();
    api.login.mockRejectedValue(new ApiError(500, 'INTERNAL_ERROR', 'ref-500'));
    renderApp(api, '/login');

    await screen.findByRole('heading', { name: 'Sign in' });
    signInForm();

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong');
    expect(screen.getByText(/Reference: ref-500/)).toBeInTheDocument();
  });

  it('asks the person to wait when there were too many attempts', async () => {
    const api = fakeApi();
    api.login.mockRejectedValue(new ApiError(429, 'RATE_LIMITED'));
    renderApp(api, '/login');

    await screen.findByRole('heading', { name: 'Sign in' });
    signInForm();

    expect(await screen.findByRole('alert')).toHaveTextContent('Too many attempts');
  });

  it('keeps the button off while the request runs', async () => {
    const api = fakeApi();
    api.login.mockReturnValue(new Promise(() => {}));
    renderApp(api, '/login');

    await screen.findByRole('heading', { name: 'Sign in' });
    signInForm();

    await waitFor(() => expect(screen.getByRole('button', { name: 'Sign in' })).toBeDisabled());
  });

  it('sends a signed-in user to the home page instead', async () => {
    const api = fakeApi();
    api.refresh.mockResolvedValue(token('access-1'));

    renderApp(api, '/login');

    expect(await screen.findByRole('heading', { name: 'Upcoming events' })).toBeInTheDocument();
  });
});

describe('the forgot password page', () => {
  it('has a link from the sign in page', async () => {
    renderApp(fakeApi(), '/login');

    expect(await screen.findByRole('link', { name: 'Forgot your password?' })).toHaveAttribute(
      'href',
      '/forgot-password',
    );
  });

  it('always says the same thing, whether or not the email has an account', async () => {
    const api = fakeApi();
    renderApp(api, '/forgot-password');

    await screen.findByRole('heading', { name: 'Forgot your password?' });
    type('Email', 'ada@example.com');
    fireEvent.click(screen.getByRole('button', { name: 'Send reset link' }));

    expect(await screen.findByRole('heading', { name: 'Check your email' })).toBeInTheDocument();
    expect(api.requestPasswordReset).toHaveBeenCalledWith({ email: 'ada@example.com' });
  });

  it('shows the reference when the request itself failed unexpectedly', async () => {
    const api = fakeApi();
    api.requestPasswordReset.mockRejectedValue(new ApiError(500, 'INTERNAL_ERROR', 'ref-777'));
    renderApp(api, '/forgot-password');

    await screen.findByRole('heading', { name: 'Forgot your password?' });
    type('Email', 'ada@example.com');
    fireEvent.click(screen.getByRole('button', { name: 'Send reset link' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong');
    expect(screen.getByText(/Reference: ref-777/)).toBeInTheDocument();
  });
});

describe('the reset password page', () => {
  it('asks for a new link when the URL has no token', async () => {
    renderApp(fakeApi(), '/reset-password');

    expect(await screen.findByRole('alert')).toHaveTextContent('This link is missing its token');
    expect(screen.getByRole('link', { name: 'Request a new link' })).toHaveAttribute('href', '/forgot-password');
  });

  it('changes the password and tells the person they were signed out everywhere else', async () => {
    const api = fakeApi();
    renderApp(api, '/reset-password?token=abc123');

    await screen.findByRole('heading', { name: 'Reset your password' });
    type('New password', 'a brand new password');
    fireEvent.click(screen.getByRole('button', { name: 'Set new password' }));

    expect(await screen.findByRole('heading', { name: 'Password changed' })).toBeInTheDocument();
    expect(api.confirmPasswordReset).toHaveBeenCalledWith({ token: 'abc123', newPassword: 'a brand new password' });
  });

  it('offers a new link when the token is invalid or expired', async () => {
    const api = fakeApi();
    api.confirmPasswordReset.mockRejectedValue(new ApiError(400, 'INVALID_OR_EXPIRED_RESET_TOKEN'));
    renderApp(api, '/reset-password?token=stale');

    await screen.findByRole('heading', { name: 'Reset your password' });
    type('New password', 'a brand new password');
    fireEvent.click(screen.getByRole('button', { name: 'Set new password' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This reset link is invalid or has expired');
    expect(screen.getByRole('link', { name: 'Request a new link' })).toHaveAttribute('href', '/forgot-password');
  });
});

describe('the registration page', () => {
  function fill() {
    type('Name', 'Ada Lovelace');
    type('Email', 'ada@example.com');
    type('Password', 'a long password');
    fireEvent.click(screen.getByRole('checkbox', { name: /Privacy Policy/ }));
    fireEvent.click(screen.getByRole('button', { name: 'Create account' }));
  }

  it('registers, signs in and goes to the home page', async () => {
    const api = fakeApi();
    renderApp(api, '/register');

    await screen.findByRole('heading', { name: 'Create an account' });
    fill();

    expect(await screen.findByRole('heading', { name: 'Upcoming events' })).toBeInTheDocument();
    expect(api.register).toHaveBeenCalledWith({
      email: 'ada@example.com',
      password: 'a long password',
      displayName: 'Ada Lovelace',
      privacyAccepted: true,
    });
    expect(screen.getByRole('link', { name: ADA.displayName })).toBeInTheDocument();
  });

  it('will not submit until the privacy policy box is ticked, and links to the policy', async () => {
    const api = fakeApi();
    renderApp(api, '/register');

    await screen.findByRole('heading', { name: 'Create an account' });
    type('Name', 'Ada Lovelace');
    type('Email', 'ada@example.com');
    type('Password', 'a long password');
    const submit = screen.getByRole('button', { name: 'Create account' });
    expect(submit).toBeDisabled();

    fireEvent.click(screen.getByRole('link', { name: 'Privacy Policy' }));
    expect(await screen.findByRole('heading', { name: 'Privacy policy' })).toBeInTheDocument();
    expect(api.register).not.toHaveBeenCalled();
  });

  it('shows what the server did not accept next to the field', async () => {
    const api = fakeApi();
    api.register.mockRejectedValue(
      new ApiError(400, 'INVALID_REQUEST', 'ref-9', [{ field: 'password', problem: 'is too common' }]),
    );
    renderApp(api, '/register');

    await screen.findByRole('heading', { name: 'Create an account' });
    fill();

    expect(await screen.findByText('Password is too common')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Please check the fields below.');
  });

  it('tells a person whose email is taken to sign in', async () => {
    const api = fakeApi();
    api.register.mockRejectedValue(new ApiError(409, 'EMAIL_ALREADY_REGISTERED'));
    renderApp(api, '/register');

    await screen.findByRole('heading', { name: 'Create an account' });
    fill();

    expect(await screen.findByRole('alert')).toHaveTextContent('already exists');
  });

  it('states the password rules from the contract', async () => {
    renderApp(fakeApi(), '/register');

    expect(await screen.findByText('10 to 72 characters.')).toBeInTheDocument();
    expect(screen.getByLabelText('Password')).toHaveAttribute('minlength', '10');
    expect(screen.getByLabelText('Password')).toHaveAttribute('maxlength', '72');
  });
});

describe('the account page', () => {
  it('sends a visitor to the sign in page and back after signing in', async () => {
    const api = fakeApi();
    renderApp(api, '/account');

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    signInForm();

    expect(await screen.findByRole('heading', { name: 'Your account' })).toBeInTheDocument();
    expect(screen.getByText('ada@example.com')).toBeInTheDocument();
    expect(screen.getByText('CUSTOMER')).toBeInTheDocument();
  });

  it('shows a signed-in user their account', async () => {
    const api = fakeApi();
    api.refresh.mockResolvedValue(token('access-1'));

    renderApp(api, '/account');

    expect(await screen.findByRole('heading', { name: 'Your account' })).toBeInTheDocument();
  });

  it('waits while it looks for a session instead of redirecting at once', async () => {
    const api = fakeApi();
    api.refresh.mockReturnValue(new Promise(() => {}));

    renderApp(api, '/account');

    expect(await screen.findByRole('status')).toHaveTextContent('Checking your session');
    expect(screen.queryByRole('heading', { name: 'Sign in' })).not.toBeInTheDocument();
  });
});

describe('My tickets', () => {
  it('has a link in the header of a signed-in customer only', async () => {
    const api = fakeApi();
    api.refresh.mockResolvedValue(token('access-1'));
    renderApp(api);

    expect(await screen.findByRole('link', { name: 'My tickets' })).toHaveAttribute('href', '/bookings');
  });

  it('is not shown to a visitor, who is sent to sign in from the list and from a booking', async () => {
    renderApp(fakeApi());
    expect(await screen.findByRole('link', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'My tickets' })).not.toBeInTheDocument();
  });

  it('sends a visitor of the list to the sign in page', async () => {
    renderApp(fakeApi(), '/bookings');

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('sends a visitor of a booking to the sign in page', async () => {
    renderApp(fakeApi(), '/bookings/booking-1');

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });
});

describe('the checkout page', () => {
  it('sends a visitor to the sign in page', async () => {
    renderApp(fakeApi(), '/bookings/booking-1/checkout');

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });
});

describe('other pages', () => {
  it('shows a not found page for an unknown path', async () => {
    renderApp(fakeApi(), '/nothing-here');

    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument();
  });
});
