import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { ApiError, fetchEvents, type NearSearch } from './api/events';
import { EventCard, EventCardSkeletons } from './EventCard';
import { rangeFor, WHEN_CHOICES, type WhenChoice } from './eventFilters';
import { useDebouncedValue } from './useDebouncedValue';
import { getCurrentPoint, PositionFailure, type PositionFailureReason } from './location/currentPosition';
import { DEFAULT_RADIUS_KM, RADIUS_CHOICES_KM, roundForSearch } from './nearMe';

/** Words for the codes a person can act on. Everything else gets the general message. */
function messageFor(error: Error): string {
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'UPSTREAM_UNAVAILABLE':
      case 'UPSTREAM_TIMEOUT':
        return 'The event service is not answering right now. Please try again in a moment.';
      case 'RATE_LIMITED':
        return 'Too many requests. Please wait a moment and try again.';
    }
  }
  return 'Something went wrong while loading events.';
}

const POSITION_PROBLEMS: Record<PositionFailureReason, string> = {
  denied: 'Location is turned off for this site. Allow it in your browser settings, or show all events.',
  unsupported: 'Your browser does not offer location on this address. You can still browse all events.',
  timeout: 'Your position took too long to find. Please try again.',
  unavailable: 'Your position could not be found right now. Please try again.',
};

const SEARCH_DELAY_MS = 300;
const MAX_SEARCH_LENGTH = 100;

export function EventList() {
  // The point of a "Near me" search lives only here, in memory. It is never saved (ADR-0015).
  const [point, setPoint] = useState<{ latitude: number; longitude: number } | null>(null);
  const [radiusKm, setRadiusKm] = useState<number>(DEFAULT_RADIUS_KM);
  const [locating, setLocating] = useState(false);
  const [problem, setProblem] = useState<PositionFailureReason | null>(null);
  const [text, setText] = useState('');
  const [when, setWhen] = useState<WhenChoice>('any');

  const q = useDebouncedValue(text.trim(), SEARCH_DELAY_MS);
  const range = rangeFor(when, new Date());
  const near: NearSearch | undefined = point ? { ...point, radiusKm } : undefined;
  const filtered = q !== '' || when !== 'any' || near !== undefined;
  const { data, error, isPending, isPlaceholderData, refetch } = useQuery({
    queryKey: ['events', { page: 0, size: 20, q, from: range.from ?? null, to: range.to ?? null, near: near ?? null }],
    queryFn: () => fetchEvents(0, 20, { q: q || undefined, from: range.from, to: range.to, near }),
    // While the next answer is on its way the list stays as it was, so it does not flash empty with every key.
    placeholderData: keepPreviousData,
  });

  async function findMe() {
    setLocating(true);
    setProblem(null);
    try {
      const found = await getCurrentPoint();
      setPoint({ latitude: roundForSearch(found.latitude), longitude: roundForSearch(found.longitude) });
    } catch (failure) {
      setProblem(failure instanceof PositionFailure ? failure.reason : 'unavailable');
    } finally {
      setLocating(false);
    }
  }

  function clearFilters() {
    setText('');
    setWhen('any');
    setPoint(null);
  }

  return (
    <>
      <div className="event-tools">
        <label className="search-field">
          <span className="visually-hidden">Search events by title</span>
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.5-3.5" />
          </svg>
          <input
            type="search"
            value={text}
            maxLength={MAX_SEARCH_LENGTH}
            placeholder="Search events by title"
            onChange={(event) => setText(event.target.value)}
          />
        </label>
        <div className="chips" role="group" aria-label="Filter events">
          {WHEN_CHOICES.map((choice) => (
            <button
              key={choice.value}
              type="button"
              className="chip"
              aria-pressed={when === choice.value}
              onClick={() => setWhen(choice.value)}
            >
              {choice.label}
            </button>
          ))}
          {point ? null : (
            <button type="button" className="chip" onClick={() => void findMe()} disabled={locating}>
              Near me
            </button>
          )}
        </div>
        {point && (
          <div className="near-me">
            <label>
              Within{' '}
              <select value={radiusKm} onChange={(event) => setRadiusKm(Number(event.target.value))}>
                {RADIUS_CHOICES_KM.map((choice) => (
                  <option key={choice} value={choice}>
                    {choice} km
                  </option>
                ))}
              </select>{' '}
              of you
            </label>{' '}
            <button type="button" onClick={() => setPoint(null)}>
              Show all events
            </button>
          </div>
        )}
        {locating && <p role="status">Finding your position…</p>}
        {problem && <p role="alert">{POSITION_PROBLEMS[problem]}</p>}
      </div>
      {isPending ? (
        <>
          <p role="status" className="visually-hidden">
            Loading events…
          </p>
          <EventCardSkeletons />
        </>
      ) : error ? (
        <div role="alert">
          <p>{messageFor(error)}</p>
          {error instanceof ApiError && error.correlationId && (
            <p>
              <small>Reference: {error.correlationId}</small>
            </p>
          )}
          <button type="button" onClick={() => void refetch()}>
            Try again
          </button>
        </div>
      ) : data.items.length === 0 ? (
        <div className="empty-state">
          <p>
            {near
              ? `No events within ${near.radiusKm} km of you. Try a larger distance, or show all events.`
              : filtered
                ? 'No events match. Try another word or another day.'
                : 'No events yet. Check back soon.'}
          </p>
          {filtered && !near && (
            <button type="button" onClick={clearFilters}>
              Show all events
            </button>
          )}
        </div>
      ) : (
        <>
          <ul aria-label="Events" aria-busy={isPlaceholderData} className="event-cards">
            {data.items.map((event) => (
              <EventCard key={event.id} event={event} showDistance={near !== undefined} />
            ))}
          </ul>
          {near && <p className="near-me-note">Events whose venue location is not known are not shown in this search.</p>}
        </>
      )}
    </>
  );
}
