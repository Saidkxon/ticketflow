import { useState, type SyntheticEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { ApiError } from '../api/problem';
import { messageForAuthError, referenceOf } from '../auth/messages';
import { useSessionStore } from '../auth/SessionContext';

// The limits of contracts/identity.openapi.yaml (PasswordResetConfirmRequest). The server checks them again.
const PASSWORD_MIN = 10;
const PASSWORD_MAX = 72;

/** Forgot password, step 2 (ADR-0016): /reset-password?token=... from the mailed link. */
export function ResetPasswordPage() {
  const store = useSessionStore();
  const [searchParams] = useSearchParams();
  const token = searchParams.get('token') ?? '';
  const [newPassword, setNewPassword] = useState('');
  const [pending, setPending] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function submit(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await store.confirmPasswordReset(token, newPassword);
      setDone(true);
    } catch (caught) {
      setError(caught);
    } finally {
      setPending(false);
    }
  }

  if (!token) {
    return (
      <div className="auth-page">
        <h1>Reset your password</h1>
        <p role="alert">This link is missing its token. Please use the link from the email, or request a new one.</p>
        <p>
          <Link to="/forgot-password">Request a new link</Link>
        </p>
      </div>
    );
  }

  if (done) {
    return (
      <div className="auth-page">
        <h1>Password changed</h1>
        <p>Your password has been changed and you have been signed out everywhere else.</p>
        <p>
          <Link to="/login">Sign in</Link>
        </p>
      </div>
    );
  }

  const invalidToken = error instanceof ApiError && error.code === 'INVALID_OR_EXPIRED_RESET_TOKEN';

  return (
    <div className="auth-page">
      <h1>Reset your password</h1>
      <form className="auth-form" onSubmit={(event) => void submit(event)}>
        <label>
          New password
          <input
            type="password"
            name="newPassword"
            autoComplete="new-password"
            required
            minLength={PASSWORD_MIN}
            maxLength={PASSWORD_MAX}
            value={newPassword}
            onChange={(event) => setNewPassword(event.target.value)}
          />
        </label>
        <p className="hint">
          {PASSWORD_MIN} to {PASSWORD_MAX} characters.
        </p>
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
          Set new password
        </button>
      </form>
      {invalidToken && (
        <p>
          <Link to="/forgot-password">Request a new link</Link>
        </p>
      )}
      <p>
        <Link to="/login">Back to sign in</Link>
      </p>
    </div>
  );
}
