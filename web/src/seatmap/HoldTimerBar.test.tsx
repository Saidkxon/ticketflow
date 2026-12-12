import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { HoldTimerBar } from './HoldTimerBar';

function fill(container: HTMLElement): HTMLElement {
  return container.querySelector('.hold-timer-fill') as HTMLElement;
}

describe('HoldTimerBar', () => {
  it('is decorative: the whole bar is aria-hidden', () => {
    const { container } = render(<HoldTimerBar id="b1" left={60_000} low={false} />);
    expect(container.querySelector('.hold-timer')).toHaveAttribute('aria-hidden', 'true');
  });

  it('starts full and shrinks as the time left drops, against what it first saw for this id', () => {
    const { container, rerender } = render(<HoldTimerBar id="b1" left={100_000} low={false} />);
    expect(Number.parseFloat(fill(container).style.width)).toBeCloseTo(100, 0);

    rerender(<HoldTimerBar id="b1" left={50_000} low={false} />);
    expect(Number.parseFloat(fill(container).style.width)).toBeCloseTo(50, 0);
  });

  it('starts full again for a new id, instead of carrying over the old share', () => {
    const { container, rerender } = render(<HoldTimerBar id="b1" left={10_000} low={false} />);
    rerender(<HoldTimerBar id="b1" left={1_000} low={false} />);
    expect(Number.parseFloat(fill(container).style.width)).toBeCloseTo(10, 0);

    rerender(<HoldTimerBar id="b2" left={200_000} low={false} />);
    expect(Number.parseFloat(fill(container).style.width)).toBeCloseTo(100, 0);
  });

  it('gets the low look only when told to', () => {
    const { container, rerender } = render(<HoldTimerBar id="b1" left={30_000} low={false} />);
    expect(fill(container)).not.toHaveClass('hold-timer-fill-low');

    rerender(<HoldTimerBar id="b1" left={30_000} low />);
    expect(fill(container)).toHaveClass('hold-timer-fill-low');
  });
});
