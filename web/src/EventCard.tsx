import { Link } from 'react-router';
import type { EventSummary } from './api/events';
import { describeDistance } from './nearMe';

const dayMonth = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short' });
const weekdayTime = new Intl.DateTimeFormat(undefined, { weekday: 'long', hour: '2-digit', minute: '2-digit' });

/**
 * The picture of an event. Photos arrive in a later pull request (ADR for photos, PR 37); until an event has one, a soft
 * green block with a picture mark stands in, so the cards already have their final shape. The date sits on it.
 */
export function EventPhoto({ startsAt, photoUrl }: { startsAt: string; photoUrl?: string }) {
  const date = new Date(startsAt);
  return (
    <div className="event-photo">
      {photoUrl ? (
        <img src={photoUrl} alt="" loading="lazy" />
      ) : (
        <svg width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
          <rect x="3" y="4" width="18" height="16" rx="3" />
          <circle cx="9" cy="10" r="2" />
          <path d="m21 16-5-5-9 9" />
        </svg>
      )}
      <span className="event-date-chip">{dayMonth.format(date)}</span>
    </div>
  );
}

/** One event in the list. The whole card is the link: the link in the title stretches over it (see styles.css). */
export function EventCard({ event, showDistance }: { event: EventSummary; showDistance: boolean }) {
  const place = [event.venueName, event.city].filter(Boolean).join(', ');
  return (
    <li className="event-card">
      <EventPhoto startsAt={event.startsAt} />
      <div className="event-body">
        <Link to={`/events/${event.id}`} className="event-link">
          <strong>{event.title}</strong>
        </Link>
        {place && <span className="event-place">{place}</span>}
        <time dateTime={event.startsAt}>{weekdayTime.format(new Date(event.startsAt))}</time>
        {showDistance && event.distanceKm != null && <span className="event-distance">{describeDistance(event.distanceKm)}</span>}
      </div>
    </li>
  );
}

/** Gray shapes in the place of the cards while the list loads. The words "Loading events" are in the list itself. */
export function EventCardSkeletons({ count = 3 }: { count?: number }) {
  return (
    <ul className="event-cards" aria-hidden="true">
      {Array.from({ length: count }, (_, index) => (
        <li key={index} className="event-card">
          <span className="skeleton event-photo" />
          <div className="event-body">
            <span className="skeleton" style={{ width: '70%', height: '1.1rem' }} />
            <span className="skeleton" style={{ width: '50%' }} />
            <span className="skeleton" style={{ width: '40%' }} />
          </div>
        </li>
      ))}
    </ul>
  );
}
