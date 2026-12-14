import { useEffect, useRef, useState } from 'react';
import { api, ApiError } from './api';
import { useSession } from './session';

type Attempt = { countedCash: string; reason: string; requestId: string };
type Status = { state: string; expectedCash: number | null; countedCash: number | null; variance: number | null; varianceReason: string | null; reviewedBy?: string; reviewReason?: string };
function hasRecordedCount(value?: Status): value is Status & { expectedCash: number; countedCash: number; variance: number } {
  return !!value && (value.state === 'CLOSED' || value.state === 'CLOSING') &&
    [value.expectedCash, value.countedCash, value.variance].every(Number.isFinite);
}
type Props = { session: string; disabled: boolean; onStateChange: (state: string) => void; onPendingChange: (value: boolean) => void; onBusyChange: (value: boolean) => void };
export default function ShiftClose({ session, disabled, onStateChange, onPendingChange, onBusyChange }: Props) {
  const { account } = useSession();
  const canClose = account?.permissions.includes('POS_SESSION_CLOSE') ?? false;
  const key = `pos-close-attempt-v1:${session}`;
  const [pending, setPending] = useState<Attempt | undefined>(() => { try { return JSON.parse(sessionStorage.getItem(key) ?? 'null') ?? undefined; } catch { return undefined; } });
  const [count, setCount] = useState(''), [reason, setReason] = useState('');
  const [status, setStatus] = useState<Status>(), [error, setError] = useState(''), [revision, setRevision] = useState(0);
  const requestVersion = useRef(0);
  useEffect(() => { onPendingChange(!!pending); }, [pending, onPendingChange]);
  useEffect(() => {
    let active = true;
    const version = requestVersion.current;
    api(`/sessions/${session}/close-status`).then(value => { if (active && version === requestVersion.current) { setStatus(value); onStateChange(value.state); } })
      .catch(() => { if (active && version === requestVersion.current) setError('Close status unavailable. Refresh after restoring connectivity.'); });
    return () => { active = false; };
  }, [session, revision, onStateChange]);
  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!canClose) { setError('POS_SESSION_CLOSE permission is required to submit or retry a close request.'); return; }
    const attempt = pending ?? { countedCash: count, reason: reason.trim(), requestId: crypto.randomUUID() };
    try { sessionStorage.setItem(key, JSON.stringify(attempt)); } catch { setError('Cannot save retry details; no close request was sent.'); return; }
    requestVersion.current += 1;
    setPending(attempt); onPendingChange(true); onBusyChange(true); setError('');
    try {
      const value: Status | undefined = await api(`/sessions/${session}/close`, attempt);
      if (!value || (!hasRecordedCount(value) && !(value.state === 'OPEN' && value.reviewedBy && value.reviewReason))) {
        throw new Error('Close response is missing the recorded drawer count.');
      }
      setStatus(value); onStateChange(value.state); sessionStorage.removeItem(key); setPending(undefined); onPendingChange(false);
      setCount(''); setReason('');
    } catch (e) {
      if (!pending && e instanceof ApiError && [400, 403, 404, 409].includes(e.status)) {
        sessionStorage.removeItem(key); setPending(undefined); onPendingChange(false);
        setError('Close request rejected. A discrepancy requires a reason; check permissions and session status.');
      } else setError('Close outcome is uncertain. Retry the same count; do not start a new shift until resolved.');
    } finally { onBusyChange(false); }
  }
  return <section aria-label="Shift closing">
    <h2>Shift closing</h2>{error && <p role="alert">{error}</p>}
    {status?.state === 'CLOSING' && <p role="status">Awaiting a different supervisor's review. Reason: {status.varianceReason}. The drawer is frozen.</p>}
    {status?.state === 'CLOSED' && <p role="status">Session closed.{status.reviewedBy ? ` Approved by ${status.reviewedBy}: ${status.reviewReason}` : ''}</p>}
    {hasRecordedCount(status) && <dl aria-label="Recorded drawer count">
        <dt>Expected cash</dt><dd>{status.expectedCash.toFixed(2)}</dd>
        <dt>Counted cash</dt><dd>{status.countedCash.toFixed(2)}</dd>
        <dt>Cash variance</dt><dd>{status.variance.toFixed(2)}</dd>
      </dl>}
    {status?.state === 'OPEN' && status.reviewedBy && <p role="status">Supervisor requested correction: {status.reviewReason}. Count the drawer again.</p>}
    {canClose && (status?.state === 'OPEN' || pending || !status) && <form onSubmit={submit}>
      <fieldset disabled={disabled || !!pending}>
        <label>Counted drawer cash <input type="number" min="0" step="0.01" required value={count} onChange={e => setCount(e.target.value)} /></label>
        <label>Variance reason (required for a discrepancy) <input maxLength={250} value={reason} onChange={e => setReason(e.target.value)} /></label>
      </fieldset>
      <button disabled={disabled}>{pending ? 'Retry same close request' : 'Reconcile and close session'}</button>
    </form>}
    <button disabled={disabled} onClick={() => { setError(''); setRevision(value => value + 1); }}>Refresh close status</button>
  </section>;
}
