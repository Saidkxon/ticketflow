import { useState, type FormEvent } from 'react';
import { formatMoney } from '../money';
import { DEFAULT_TEST_CARD, TEST_CARDS, groupDigits } from './testCards';

interface Props {
  totalMinor: number;
  currency: string;
  busy: boolean;
  onPay: (testCard: string) => void;
}

/**
 * The payment form. Payments here are a simulation (ADR-0006): there is no field for a card number, only a choice
 * between the test cards, each with what it does, so nobody can send a real card number from this page.
 */
export function CardForm({ totalMinor, currency, busy, onPay }: Props) {
  const [card, setCard] = useState(DEFAULT_TEST_CARD);

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!busy) {
      onPay(card);
    }
  }

  return (
    <form onSubmit={submit} aria-labelledby="pay-heading">
      <h2 id="pay-heading">Pay</h2>
      <p className="hint">
        This is a test payment. No real card is used and no money is taken. Choose the test card that gives the result
        you want to see.
      </p>
      <fieldset>
        <legend>Test card</legend>
        <div className="test-cards">
          {TEST_CARDS.map((option) => (
            <label key={option.number}>
              <input
                type="radio"
                name="testCard"
                value={option.number}
                checked={card === option.number}
                onChange={() => setCard(option.number)}
              />{' '}
              {option.name} — {groupDigits(option.number)}
              <span className="hint">{option.outcome}</span>
            </label>
          ))}
        </div>
      </fieldset>
      <button type="submit" disabled={busy}>
        {busy ? 'Starting the payment…' : `Pay ${formatMoney(totalMinor, currency)}`}
      </button>
    </form>
  );
}
