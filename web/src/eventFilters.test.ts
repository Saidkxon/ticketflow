import { describe, expect, it } from 'vitest';
import { rangeFor } from './eventFilters';

// Dates are built in local time, the way the code reads them, so the tests hold in every time zone.
const local = (year: number, month: number, day: number, hour = 0) => new Date(year, month - 1, day, hour);
const asLocal = (iso: string) => new Date(iso);

describe('rangeFor', () => {
  it('has no limits for All', () => {
    expect(rangeFor('any', local(2026, 12, 2, 10))).toEqual({});
  });

  it('is today from midnight to the next midnight', () => {
    const range = rangeFor('today', local(2026, 12, 2, 15));

    expect(asLocal(range.from!).getTime()).toBe(local(2026, 12, 2).getTime());
    expect(asLocal(range.to!).getTime()).toBe(local(2026, 12, 3).getTime());
  });

  it('gives the same request for the whole day, so the list is not fetched again as time passes', () => {
    expect(rangeFor('today', local(2026, 12, 2, 0))).toEqual(rangeFor('today', local(2026, 12, 2, 23)));
  });

  it('is seven days counting today for Next 7 days', () => {
    const range = rangeFor('week', local(2026, 12, 2, 15));

    expect(asLocal(range.from!).getTime()).toBe(local(2026, 12, 2).getTime());
    expect(asLocal(range.to!).getTime()).toBe(local(2026, 12, 9).getTime());
  });

  it('is the coming Saturday and Sunday on a weekday', () => {
    // 2026-12-02 is a Wednesday.
    const range = rangeFor('weekend', local(2026, 12, 2, 10));

    expect(asLocal(range.from!).getTime()).toBe(local(2026, 12, 5).getTime());
    expect(asLocal(range.to!).getTime()).toBe(local(2026, 12, 7).getTime());
  });

  it('is what is left of the weekend when today is Saturday or Sunday', () => {
    const saturday = rangeFor('weekend', local(2026, 12, 5, 11));
    const sunday = rangeFor('weekend', local(2026, 12, 6, 11));

    expect(asLocal(saturday.from!).getTime()).toBe(local(2026, 12, 5).getTime());
    expect(asLocal(saturday.to!).getTime()).toBe(local(2026, 12, 7).getTime());
    expect(asLocal(sunday.from!).getTime()).toBe(local(2026, 12, 6).getTime());
    expect(asLocal(sunday.to!).getTime()).toBe(local(2026, 12, 7).getTime());
  });

  it('writes the times the way the API wants them: UTC with a trailing Z and no fraction', () => {
    const range = rangeFor('today', local(2026, 12, 2, 15));

    expect(range.from).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/);
    expect(range.to).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/);
  });
});
