import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MyTicketsPage } from './MyTicketsPage';
import { booking, json, problem, renderAt, stubFetch } from './testSupport';

afterEach(() => vi.unstubAllGlobals());

const page = (items: unknown[], pageNumber = 0, totalItems = items.length) =>
  json(200, { items, page: pageNumber, size: 20, totalItems });

function renderList() {
  return renderAt('/bookings', 'bookings', <MyTicketsPage />);
}

describe('My tickets', () => {
  it('lists the bookings with the event, a status in words, the seats and the total', async () => {
    stubFetch(() =>
      page([booking('CONFIRMED', 'b1'), { ...booking('HELD', 'b2'), seats: [booking('HELD').seats[0]], totalMinor: 20000000 }]),
    );
    renderList();

    const list = await screen.findByRole('list', { name: 'Your bookings' });
    const rows = within(list).getAllByRole('listitem');
    expect(rows).toHaveLength(2);
    await waitFor(() => expect(within(rows[0]).getByRole('link', { name: 'Spring Concert' })).toHaveAttribute('href', '/events/event-1'));
    expect(within(rows[0]).getByTestId('status')).toHaveTextContent('Confirmed');
    expect(rows[0]).toHaveTextContent('2 seats');
    expect(rows[0]).toHaveTextContent('400,000 UZS');
    expect(within(rows[0]).getByRole('link', { name: 'Details' })).toHaveAttribute('href', '/bookings/b1');
    expect(within(rows[1]).getByTestId('status')).toHaveTextContent('Waiting for payment');
    expect(rows[1]).toHaveTextContent('1 seat ·');
  });

  it('shows a plain "Event" when Catalog does not know the event any more', async () => {
    const mock = stubFetch(() => page([{ ...booking('EXPIRED', 'b1'), eventId: 'gone' }]));
    mock.mockImplementation((input: string) =>
      Promise.resolve(input.startsWith('/api/v1/events/') ? problem(404, 'NOT_FOUND') : page([{ ...booking('EXPIRED', 'b1'), eventId: 'gone' }])),
    );
    renderList();

    expect(await screen.findByText('Event')).toBeInTheDocument();
    expect(screen.getByTestId('status')).toHaveTextContent('Expired');
  });

  it('says so when there are no bookings', async () => {
    stubFetch(() => page([]));
    renderList();

    expect(await screen.findByText(/You have no bookings yet/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Find an event' })).toHaveAttribute('href', '/');
    expect(screen.queryByRole('navigation', { name: 'Pages of bookings' })).not.toBeInTheDocument();
  });

  it('moves between pages', async () => {
    const mock = stubFetch((url) =>
      url.includes('page=1') ? page([booking('CANCELLED', 'old')], 1, 45) : page([booking('CONFIRMED', 'new')], 0, 45),
    );
    renderList();

    expect(await screen.findByText('Page 1 of 3')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Newer' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Older' }));

    await waitFor(() => expect(screen.getByRole('link', { name: 'Details' })).toHaveAttribute('href', '/bookings/old'));
    expect(screen.getByText('Page 2 of 3')).toBeInTheDocument();
    expect(mock.mock.calls.some(([url]) => url === '/api/v1/bookings?page=1&size=20')).toBe(true);
  });

  it('offers to try again when the list cannot be loaded', async () => {
    let fail = true;
    stubFetch(() => (fail ? problem(503, 'UPSTREAM_UNAVAILABLE') : page([booking('CONFIRMED', 'b1')])));
    renderList();

    expect(await screen.findByRole('alert')).toHaveTextContent('could not be loaded');
    fail = false;
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));

    expect(await screen.findByRole('list', { name: 'Your bookings' })).toBeInTheDocument();
  });
});
