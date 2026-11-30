import { Link } from 'react-router';
import { useEventSummary } from './useEventSummary';

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

/** The title (and, with `detail`, the date and place) of the event of a booking, with a link to its page. */
export function EventLabel({ eventId, detail = false }: { eventId: string; detail?: boolean }) {
  const event = useEventSummary(eventId);
  if (!event.data) {
    return <span>{event.isPending ? 'Loading event…' : 'Event'}</span>;
  }
  return (
    <>
      <Link to={`/events/${encodeURIComponent(eventId)}`}>{event.data.title}</Link>
      {detail && (
        <>
          <br />
          <time dateTime={event.data.startsAt}>{dateFormat.format(new Date(event.data.startsAt))}</time>
          <br />
          {event.data.venueName}, {event.data.city}
        </>
      )}
    </>
  );
}
