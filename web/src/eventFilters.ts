/** The "when" choices on the event list. Each one is a range of start times, computed in the visitor's own time zone. */
export type WhenChoice = 'any' | 'today' | 'weekend' | 'week';

export const WHEN_CHOICES: ReadonlyArray<{ value: WhenChoice; label: string }> = [
  { value: 'any', label: 'All' },
  { value: 'today', label: 'Today' },
  { value: 'weekend', label: 'This weekend' },
  { value: 'week', label: 'Next 7 days' },
];

export interface TimeRange {
  /** ISO 8601 in UTC, at or after. */
  from?: string;
  /** ISO 8601 in UTC, before. */
  to?: string;
}

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}

function addDays(date: Date, days: number): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate() + days);
}

/** The API wants a trailing Z and no fraction of a second is needed. */
function iso(date: Date): string {
  return date.toISOString().replace(/\.\d{3}Z$/, 'Z');
}

/**
 * The range of a choice, measured from the start of today so that the same choice gives the same request all day (and
 * the list is not fetched again every second). "This weekend" is the coming Saturday and Sunday, or what is left of
 * this weekend when today is one of them. "Next 7 days" is today and the six days after it.
 */
export function rangeFor(choice: WhenChoice, now: Date): TimeRange {
  const today = startOfDay(now);
  switch (choice) {
    case 'any':
      return {};
    case 'today':
      return { from: iso(today), to: iso(addDays(today, 1)) };
    case 'week':
      return { from: iso(today), to: iso(addDays(today, 7)) };
    case 'weekend': {
      const day = today.getDay(); // 0 Sunday ... 6 Saturday
      if (day === 6) {
        return { from: iso(today), to: iso(addDays(today, 2)) };
      }
      if (day === 0) {
        return { from: iso(today), to: iso(addDays(today, 1)) };
      }
      const saturday = addDays(today, 6 - day);
      return { from: iso(saturday), to: iso(addDays(saturday, 2)) };
    }
  }
}
