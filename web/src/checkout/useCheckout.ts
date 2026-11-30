import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useRef, useState } from 'react';
import { getBooking, startPayment, type Fetcher } from '../api/booking';
import { anchorHold, monotonicNow, type ActiveHold } from '../seatmap/holdClock';
import { bookingChanged, payErrorMessage } from './messages';

/** ADR-0011: ask after 2 seconds, then 0.5 seconds later each time, at most every 5 seconds. */
export function pollDelay(pollsSoFar: number): number {
  return Math.min(5_000, 2_000 + 500 * pollsSoFar);
}

export interface CheckoutMessage {
  kind: 'alert' | 'status';
  text: string;
}

/**
 * One booking on the checkout page (FR-15, ADR-0011): reads it, starts a payment and follows it. While the booking is
 * PAYMENT_PENDING the booking is read again (2 s, backing off to 5 s; the tab pauses it while hidden). Success is only
 * ever shown when the server says CONFIRMED, and a failed read is just tried again: it never shows a failure.
 *
 * `declined` is true when a payment that was started on this page has ended and the booking is HELD again: the same
 * booking can be paid again (up to 3 attempts, ADR-0006).
 */
export function useCheckout(bookingId: string, fetcher: Fetcher) {
  const client = useQueryClient();
  const key = ['booking', bookingId];
  // The update count of the booking when the current wait for a payment began; the delay grows from there.
  const pollBase = useRef(1);
  const working = useRef(false);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<CheckoutMessage | null>(null);
  const [started, setStarted] = useState(false);

  const query = useQuery({
    queryKey: key,
    staleTime: 0,
    gcTime: 0,
    refetchOnWindowFocus: false,
    queryFn: async ({ signal }): Promise<ActiveHold> => {
      const sentAt = monotonicNow();
      return anchorHold(await getBooking(fetcher, bookingId, signal), sentAt);
    },
    // Polling pauses while the tab is hidden (the default of refetchIntervalInBackground) and stops at any state but
    // PAYMENT_PENDING, which includes HELD again after a failed attempt. This function is called more than once per
    // answer, so it must not count anything itself: the delay comes from the update count of the booking.
    refetchInterval: (current) => {
      if (current.state.data?.booking.status !== 'PAYMENT_PENDING') {
        return false;
      }
      return pollDelay(Math.max(0, current.state.dataUpdateCount - pollBase.current));
    },
  });
  const hold = query.data ?? null;
  const status = hold?.booking.status ?? null;

  const refresh = useCallback(() => void query.refetch(), [query]);

  const pay = useCallback(
    async (testCard: string) => {
      if (working.current) {
        return;
      }
      working.current = true;
      setBusy(true);
      setMessage(null);
      setStarted(false);
      const sentAt = monotonicNow();
      try {
        const booking = await startPayment(fetcher, bookingId, testCard);
        client.setQueryData(key, anchorHold(booking, sentAt));
        pollBase.current = client.getQueryState(key)?.dataUpdateCount ?? 1;
        setStarted(true);
      } catch (error) {
        if (bookingChanged(error)) {
          // The booking is not what this page thought (another tab paid, the hold ended): show what it is now.
          setStarted(true);
          await query.refetch();
          pollBase.current = client.getQueryState(key)?.dataUpdateCount ?? 1;
        } else {
          setMessage({ kind: 'alert', text: payErrorMessage(error) });
        }
      } finally {
        working.current = false;
        setBusy(false);
      }
    },
    // eslint-disable-next-line react-hooks/exhaustive-deps -- key is rebuilt from bookingId on every render
    [bookingId, client, fetcher, query],
  );

  return {
    hold,
    status,
    loading: query.isPending,
    error: query.isError && hold === null ? query.error : null,
    /** A read failed while a payment runs: the page keeps polling and says so. */
    reconnecting: query.isRefetchError && status === 'PAYMENT_PENDING',
    busy,
    message,
    declined: started && status === 'HELD',
    pay,
    refresh,
  };
}
