import { useQuery } from '@tanstack/react-query';
import { fetchEvent } from '../api/events';

/**
 * The public summary of an event, for the title and date next to a booking. Bookings carry only the event ID, and an
 * event that is no longer on sale may be gone from Catalog: then the data is missing and the page shows a plain
 * "Event". It shares its cache entry with the event page.
 */
export function useEventSummary(eventId: string) {
  return useQuery({
    queryKey: ['event', eventId],
    queryFn: ({ signal }) => fetchEvent(eventId, signal),
    retry: false,
    staleTime: 60_000,
  });
}
