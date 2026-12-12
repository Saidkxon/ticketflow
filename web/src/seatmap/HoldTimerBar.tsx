import { useState } from 'react';

interface Props {
  /** A key that identifies what is being timed (a booking ID): a new one resets the bar to full. */
  id: string;
  /** Time left, in milliseconds. */
  left: number;
  /** True once there is less than a minute left, to turn the bar (and the text next to it) red. */
  low: boolean;
}

/**
 * A shrinking bar alongside a countdown, for a hold or a payment running out. It is decoration only (aria-hidden):
 * the countdown text next to it already carries the number to assistive tech. The share shown is of what was left
 * the first time this bar saw this ID, captured by comparing during render (the pattern React itself recommends for
 * resetting state when a prop changes, rather than an effect, so there is no extra render).
 */
export function HoldTimerBar({ id, left, low }: Props) {
  const [seenId, setSeenId] = useState(id);
  const [totalMs, setTotalMs] = useState(() => Math.max(left, 1));
  if (id !== seenId) {
    setSeenId(id);
    setTotalMs(Math.max(left, 1));
  }
  const percentLeft = Math.max(0, Math.min(100, (left / totalMs) * 100));

  return (
    <div className="hold-timer" aria-hidden="true">
      <div className="hold-timer-track">
        <div
          className={low ? 'hold-timer-fill hold-timer-fill-low' : 'hold-timer-fill'}
          style={{ width: `${percentLeft}%` }}
        />
      </div>
    </div>
  );
}
