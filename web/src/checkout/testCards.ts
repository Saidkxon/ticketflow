/**
 * The test cards of the simulated payment provider (contracts/booking.openapi.yaml, PayRequest). The checkout page
 * offers exactly these, so no real card number can be typed or sent. The number decides how the payment ends.
 */
export interface TestCard {
  number: string;
  name: string;
  outcome: string;
}

export const TEST_CARDS: readonly TestCard[] = [
  { number: '4242424242424242', name: 'Success', outcome: 'The payment succeeds.' },
  { number: '4000000000000002', name: 'Declined', outcome: 'The payment is declined. You can try again.' },
  {
    number: '4000000000000259',
    name: 'Slow bank',
    outcome: 'The bank does not answer for a while, then the payment turns out to have succeeded.',
  },
  {
    number: '4000000000000077',
    name: 'Reported twice',
    outcome: 'The payment succeeds and the bank reports it twice. You are charged once.',
  },
];

export const DEFAULT_TEST_CARD = TEST_CARDS[0].number;

/** "4242 4242 4242 4242" */
export function groupDigits(number: string): string {
  return number.replace(/(\d{4})(?=\d)/g, '$1 ');
}
