import { useState, type FormEvent } from 'react';
import { api } from './api';
import type { PosProduct } from './PosCatalogue';
import type { Receipt } from './types';

type Estimate = {
  replacementName: string;
  quantity: number;
  replacementTotal: number;
  returnValue: number;
  difference: number;
  returnQuoteHash?: string;
};

type Props = { returnId: string; sessionId: string; simulated: boolean; disabled: boolean; canReserve: boolean; onReceipt?: (receipt: Receipt) => void };
const money = (amount: number) => Number(amount).toFixed(2);

export default function ExchangeEstimate({ returnId, sessionId, simulated, disabled, canReserve, onReceipt }: Props) {
  const [code, setCode] = useState('');
  const [quantity, setQuantity] = useState('1');
  const [estimate, setEstimate] = useState<Estimate>();
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [search, setSearch] = useState('');
  const [searching, setSearching] = useState(false);
  const [results, setResults] = useState<PosProduct[]>();
  const [searchError, setSearchError] = useState('');
  const [reservationKey, setReservationKey] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const [hold, setHold] = useState<{ id: string; expiresAt: string; status: string }>();
  const locked = disabled || busy || searching;
  const units = Number(quantity);
  const valid = code.trim().length > 0 && Number.isInteger(units) && units >= 1 && units <= 10000;

  async function findReplacements(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const query = search.trim();
    if (locked || !query) return;
    setSearching(true);
    setSearchError('');
    setResults(undefined);
    const params = new URLSearchParams({ q: query, inStock: 'true', size: '12' });
    try {
      const page: { items: PosProduct[] } = await api(`/catalogue?${params}`);
      setResults(page.items);
    } catch (failure) {
      setSearchError(failure instanceof Error ? failure.message : 'Replacement search unavailable.');
    } finally {
      setSearching(false);
    }
  }

  function chooseCode(value: string) {
    setCode(value);
    setEstimate(undefined);
    setError('');
  }

  async function calculate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (locked || !valid) return;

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
      setReservationKey(crypto.randomUUID());
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Exchange estimate unavailable.');
    } finally {
      setBusy(false);
    }
  }

  async function reserve() {
    if (locked || !canReserve || !estimate?.returnQuoteHash || hold || !reservationKey) return;
    setBusy(true);
    setError('');
    try {
      setHold(await api('/refunds', {
        returnId, sessionId, reason: 'Reserve replacement stock', quoteHash: estimate.returnQuoteHash,
        confirmation: 'RESERVE_EXCHANGE',
        exchangeReservation: { code: code.trim(), quantity: units, simulated, replacementTotal: estimate.replacementTotal },
      }, reservationKey));
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Stock hold could not be confirmed. Retry the same reservation.');
    } finally {
      setBusy(false);
    }
  }

  async function settle() {
    if (locked || !confirmed || !hold || !estimate?.returnQuoteHash || !onReceipt) return;
    setBusy(true);
    setError('');
    try {
      const receipt: Receipt = await api('/refunds', {
        returnId, sessionId, reason: 'Simulated replacement exchange', quoteHash: estimate.returnQuoteHash,
        confirmation: 'SETTLE_EXCHANGE_MOCK',
        exchangeSettlement: { replacementOrderId: hold.id, difference: estimate.difference, originalTerminal: simulated },
      }, reservationKey);
      onReceipt(receipt);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Exchange settlement is unconfirmed. Retry the same hold.');
    } finally {
      setBusy(false);
    }
  }

  return <section aria-label="Exchange estimate">
    <p>Review the difference, reserve the replacement, then confirm the simulated adjustment.</p>
    <details hidden={!!hold}>
      <summary>Find replacement by name</summary>
      <form onSubmit={findReplacements}>
        <label>Replacement product name
          <input value={search} maxLength={120} disabled={locked}
            onChange={event => { setSearch(event.target.value); setResults(undefined); setSearchError(''); }}/>
        </label>
        <button disabled={locked || !search.trim()}>{searching ? 'Searching…' : 'Search replacement products'}</button>
      </form>
      {searchError && <p role="alert">{searchError}</p>}
      {results && <p role="status">{results.length ? `Showing ${results.length} in-stock matches. Refine the name to narrow your search.` : 'No in-stock replacements matched.'}</p>}
      {results && results.length > 0 && <ul className="return-lines">
        {results.map(product => <li key={product.id}>
          <strong>{product.name}</strong>
          <small>{product.sku} · {product.quantity} available</small>
          <button type="button" className="secondary" disabled={locked}
            onClick={() => chooseCode(product.sku)}>Select {product.name} ({product.sku})</button>
        </li>)}
      </ul>}
    </details>
    <form onSubmit={calculate} hidden={!!hold}>
      <label>Replacement SKU or barcode
        <input value={code} maxLength={80} disabled={locked}
          onChange={event => chooseCode(event.target.value)}/>
      </label>
      <label>Replacement quantity
        <input type="number" min="1" max="10000" value={quantity} disabled={locked}
          onChange={event => { setQuantity(event.target.value); setEstimate(undefined); setError(''); }}/>
      </label>
      <button disabled={locked || !valid}>{busy ? 'Calculating…' : 'Calculate exchange difference'}</button>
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
    {canReserve && estimate?.returnQuoteHash && !hold &&
      <button type="button" disabled={locked} onClick={() => void reserve()}>Reserve replacement stock</button>}
    {hold && <p role="status">
      Replacement reservation {hold.id} · {hold.status} · Expires {new Date(hold.expiresAt).toLocaleString()}.
      Open Held &amp; Completed Bills to cancel it. No payment or refund has been recorded.
    </p>}
    {hold?.status === 'DRAFT' && onReceipt && <>
      <label className="checkbox-label">
        <input type="checkbox" checked={confirmed} disabled={locked}
          onChange={event => setConfirmed(event.target.checked)}/>
        Confirm mock exchange adjustment. No funds will move.
      </label>
      <button type="button" disabled={locked || !confirmed} onClick={() => void settle()}>
        Settle mock exchange and open receipt
      </button>
    </>}
  </section>;
}
