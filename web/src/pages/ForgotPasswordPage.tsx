import { useState, type SyntheticEvent } from 'react';
import { Link } from 'react-router';
import { messageForAuthError, referenceOf } from '../auth/messages';
import { useSessionStore } from '../auth/SessionContext';

/**
 * Forgot password, step 1 (ADR-0016). Always says the same thing on success, whether or not the email has an
 * account, so this page cannot be used to find out which emails are registered.
 */
export function ForgotPasswordPage() {
  const store = useSessionStore();
  const [email, setEmail] = useState('');
  const [pending, setPending] = useState(false);
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function submit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await store.requestPasswordReset(email.trim());
      setSent(true);
    } catch (caught) {
      setError(caught);
    } finally {
      setPending(false);
    }
  }

  if (sent) {
    return (
      <div className="auth-page">
        <h1>Check your email</h1>
        <p>
          If an account exists for that email, we have sent a link to reset the password. It works for 30 minutes.
        </p>
        <p>
          <Link to="/login">Back to sign in</Link>
        </p>
      </div>
    );
  }

  return (
    <div className="auth-page">
      <h1>Forgot your password?</h1>
      <p className="auth-lead">Enter your email and we will send you a link to choose a new one.</p>
      <form className="auth-form" onSubmit={(event) => void submit(event)}>
        <label>
          Email
          <input
            type="email"
            name="email"
            autoComplete="email"
            required
            maxLength={254}
            value={email}
            onChange={(event) => setEmail(event.target.value)}
          />
        </label>
        {error !== null && (
          <div role="alert">
            <p>{messageForAuthError(error)}</p>
            {referenceOf(error) && (
              <p>
                <small>Reference: {referenceOf(error)}</small>
              </p>
            )}
          </div>
        )}
        <button type="submit" className="auth-submit" disabled={pending}>
          Send reset link
        </button>
      </form>
      <p>
        <Link to="/login">Back to sign in</Link>
      </p>
    </div>
  );
}
