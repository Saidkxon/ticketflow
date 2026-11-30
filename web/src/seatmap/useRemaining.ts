import { useEffect, useState } from 'react';
import { monotonicNow, remainingMs, type ActiveHold } from './holdClock';

/**
 * The time left of a hold in milliseconds, re-read twice a second and when the tab becomes visible again. The time is
 * read from the monotonic clock, never counted, so a hidden tab (whose timers run rarely) is right at once.
 */
export function useRemaining(hold: ActiveHold): number {
  const [now, setNow] = useState(monotonicNow);
  useEffect(() => {
    const tick = () => setNow(monotonicNow());
    tick();
    const id = setInterval(tick, 500);
    document.addEventListener('visibilitychange', tick);
    return () => {
      clearInterval(id);
      document.removeEventListener('visibilitychange', tick);
    };
  }, [hold]);
  return remainingMs(hold, now);
}
