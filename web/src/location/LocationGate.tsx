import { useCallback, type ReactNode } from 'react';
import { sendPosition, type PositionRequest } from '../api/location';
import { useSessionStore } from '../auth/SessionContext';
import { useConsent } from './useConsent';
import { useGeolocationAccess } from './useGeolocationAccess';
import { usePositionSender } from './usePositionSender';

/**
 * Sends the person's position in the background. Accepting the privacy policy at registration is the consent
 * itself (ADR-0015, amended 2026-12-15): there is no gate, no loading screen and no account-page setting; tracking
 * just starts. It never changes what is shown: the app renders normally whether consent is still loading, needs
 * answering again (the text changed), or the browser refuses location access. Minimum is treated as "on" too only
 * so an account that still holds it (from before the 2026-12-13 amendment) keeps being tracked at its own
 * retention until something changes its answer.
 */
export function LocationGate({ children }: { children: ReactNode }) {
  const { query } = useConsent();
  const consent = query.data;
  const tracking = consent !== undefined && !consent.needsAnswer && (consent.level === 'FULL' || consent.level === 'MINIMUM');
  return <Tracking enabled={tracking}>{children}</Tracking>;
}

function Tracking({ children, enabled }: { children: ReactNode; enabled: boolean }) {
  const store = useSessionStore();
  const access = useGeolocationAccess(enabled);
  const send = useCallback((point: PositionRequest) => sendPosition(store.authorizedFetch, point), [store]);
  usePositionSender(send, enabled && access.state === 'granted');
  return <>{children}</>;
}
