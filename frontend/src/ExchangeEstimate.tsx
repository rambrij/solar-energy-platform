import { useState, type FormEvent } from 'react';
import { api } from './api';

type Estimate = {
  replacementName: string;
  quantity: number;
  replacementTotal: number;
  returnValue: number;
  difference: number;
};

type Props = { returnId: string; sessionId: string; simulated: boolean; disabled: boolean };
const money = (amount: number) => Number(amount).toFixed(2);

export default function ExchangeEstimate({ returnId, sessionId, simulated, disabled }: Props) {
  const [code, setCode] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [estimate, setEstimate] = useState<Estimate>();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const units = Number(quantity);
  const valid = code.trim().length > 0 && Number.isInteger(units) && units >= 1 && units <= 10000;

  async function calculate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (disabled || busy || !valid) return;

    setBusy(true);
    setError('');
    setEstimate(undefined);
    const params = new URLSearchParams({
      sessionId,
      simulated: String(simulated),
      replacementCode: code.trim(),
      replacementQuantity: String(units),
    });
    try {
      setEstimate(await api(`/refunds/quote/${encodeURIComponent(returnId)}?${params}`));
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Exchange estimate unavailable.');
    } finally {
      setBusy(false);
    }
  }

  return <section aria-label="Exchange estimate">
    <p>Estimate only. Stock is not reserved and no payment or refund is recorded.</p>
    <form onSubmit={calculate}>
      <label>Replacement SKU or barcode
        <input value={code} maxLength={80} disabled={disabled || busy}
          onChange={event => { setCode(event.target.value); setEstimate(undefined); setError(''); }}/>
      </label>
      <label>Replacement quantity
        <input type="number" min="1" max="10000" value={quantity} disabled={disabled || busy}
          onChange={event => { setQuantity(event.target.value); setEstimate(undefined); setError(''); }}/>
      </label>
      <button disabled={disabled || busy || !valid}>{busy ? 'Calculating…' : 'Calculate exchange difference'}</button>
    </form>
    {error && <p role="alert">{error}</p>}
    {estimate && <div role="status">
      <p>{estimate.replacementName} × {estimate.quantity}</p>
      <dl>
        <div><dt>Replacement total</dt><dd>{money(estimate.replacementTotal)}</dd></div>
        <div><dt>Original return value</dt><dd>{money(estimate.returnValue)}</dd></div>
        <div><dt>{estimate.difference > 0 ? 'Estimated amount to collect' : estimate.difference < 0 ? 'Estimated amount to refund' : 'Price difference'}</dt>
          <dd>{money(Math.abs(estimate.difference))}</dd></div>
      </dl>
    </div>}
  </section>;
}
