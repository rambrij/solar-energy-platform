import {useState,type FormEvent} from 'react';
import {api} from './api';
import {marketplaceApi} from './marketplaceApi';
import SaleReceipt from './SaleReceipt';
import type {Receipt} from './types';

const codePattern = /^[A-Za-z0-9_-]{43}$/;

export function IssueGuestReceiptCode({orderId}: {orderId: string}) {
  const [code,setCode]=useState('');
  const [error,setError]=useState('');
  const [busy,setBusy]=useState(false);

  async function issue() {
    setBusy(true);
    setCode('');
    setError('');
    try {
      const value=await api(`/receipts/${encodeURIComponent(orderId)}/guest-code`,{});
      if (!codePattern.test(value?.code??'')) throw new Error('Invalid receipt code');
      setCode(value.code);
    } catch {
      setError('Could not issue a receipt code. Check the connection and try again.');
    } finally {
      setBusy(false);
    }
  }

  return <section aria-label="Guest receipt access">
    <p>Give the code to the buyer. Issuing another code replaces the previous one.</p>
    <button type="button" disabled={busy} onClick={()=>void issue()}>Issue guest receipt code</button>
    {error&&<p role="alert">{error}</p>}
    {code&&<div role="status"><label>Guest receipt code <input value={code} readOnly onFocus={event=>event.target.select()}/></label>
      <a href="/guest-receipt" target="_blank" rel="noopener noreferrer">Open guest receipt page</a>
    </div>}
  </section>;
}

export default function GuestReceiptAccess() {
  const [code,setCode]=useState('');
  const [receipt,setReceipt]=useState<Receipt>();
  const [error,setError]=useState('');
  const [busy,setBusy]=useState(false);

  async function view(event:FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const proof=code.trim();
    if (!codePattern.test(proof)||busy) return;
    setCode('');
    setReceipt(undefined);
    setError('');
    setBusy(true);
    try {
      setReceipt(await marketplaceApi('/api/v1/marketplace/guest-receipts/access','POST',{code:proof}));
    } catch {
      setError('Receipt unavailable. Check the code or ask the store for a new one.');
    } finally {
      setBusy(false);
    }
  }

  return <main className="workspace">
    <h1>Find your guest receipt</h1>
    <form onSubmit={view}>
      <label>Guest receipt code <input type="password" autoComplete="off" maxLength={43} value={code}
        disabled={busy} onChange={event=>{setReceipt(undefined);setError('');setCode(event.target.value);}} /></label>
      <button disabled={busy||!codePattern.test(code.trim())}>View receipt</button>
    </form>
    {error&&<p role="alert">{error}</p>}
    {receipt&&<SaleReceipt receipt={receipt}/>}
  </main>;
}
