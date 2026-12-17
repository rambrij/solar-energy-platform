import { useEffect, useId, useRef, useState } from 'react';
import { useSession } from './session';
import { api, ApiError } from './api';
import { marketplaceApi, MarketplaceError } from './marketplaceApi';
import type {Draft} from './draftTypes';
import {hasIssuedPosReceipt,type Receipt} from './types';
import CashTender from './CashTender';
import type {SaleDiscounts} from './BillingBasket';
import {assessCash} from './cashTenderMath';
import {canTenderReservation} from './reservedTenderPolicy';
import DraftReferenceRecovery from './DraftReferenceRecovery';
import PaymentCheckout from './PaymentCheckout';
import CheckoutSteps from './CheckoutSteps';
import {customerReservationPath,navigateTo} from './navigation';
import {marketplaceMoney} from './marketplaceMoney';
import SplitTenderCheckout from './SplitTenderCheckout';
import WalkInCustomer from './WalkInCustomer';
import type {BuyerDetails} from './BuyerDetailsForm';
import {countDrafts,filterDrafts,formatTimeLeft,heldTabs,type HeldTab} from './heldBills';

type Attempt = { action: 'create' | 'cancel' | 'cash'; id?: string; body: unknown; key?: string; needsDeliveryAddress?: boolean };
type Props = { mode: 'online' | 'pos'; session?: string; cartId?: string | null; cartLoading?: boolean; cartSummary?: {vendorName:string;total:number}; items?: { productId: number; quantity: number }[]; invoiceRequested?: boolean; buyer?:BuyerDetails; discounts?:SaleDiscounts; disabled?: boolean; createDisabled?: boolean; onBlocked?: (value: boolean) => void; onReceipt?: (value: Receipt, finalized: boolean) => void; onStockChange?: () => void; onDraftCreated?: () => void; onPaymentComplete?: () => void };
export default function ReservedDrafts({ mode, session, cartId, cartLoading = false, cartSummary, items = [], invoiceRequested = false, buyer, discounts, disabled = false, createDisabled = false, onBlocked, onReceipt, onStockChange, onDraftCreated, onPaymentComplete }: Props) {
  const {account}=useSession();
  const canCreate=mode!=='pos'||!!account?.permissions.includes('POS_SALE_CREATE');
  const canCancel=mode!=='pos'||!!account?.permissions.includes('POS_SALE_CANCEL');
  const canCashTender=mode!=='pos'||!!account?.permissions.includes('POS_TENDER_CASH_RECORD');
  const canExternalTender=mode!=='pos'||!!account?.permissions.includes('POS_TENDER_EXTERNAL_RECORD');
  const canViewReceipt=mode!=='pos'||!!account?.permissions.includes('POS_RECEIPT_VIEW');
  const storageKey = mode === 'pos' ? `pos-reserved-attempt-v1:${session}` : 'online-reserved-attempt-v1';
  const [pending, setPending] = useState<Attempt | undefined>(() => { try { return JSON.parse(sessionStorage.getItem(storageKey) ?? 'null') ?? undefined; } catch { return undefined; } });
  const [drafts, setDrafts] = useState<Draft[]>([]), [busy, setBusy] = useState(false), [error, setError] = useState(''),[statusFailed,setStatusFailed]=useState(false);
  const [recovered,setRecovered]=useState<Draft>(),[now,setNow]=useState(Date.now);
  const visibleDrafts=recovered?[recovered,...drafts.filter(draft=>draft.id!==recovered.id)]:drafts;
  const [cashByDraft,setCashByDraft]=useState<Record<string,string>>({}),[reasonByDraft,setReasonByDraft]=useState<Record<string,string>>({});
  const [tab,setTab]=useState<HeldTab>('all');
  const [deliveryAddress,setDeliveryAddress]=useState('');
  const deliveryAddressId=useId();
  const generation = useRef(0);
  const [paymentBusy,setPaymentBusy]=useState(false);
  const [loadingOrders,setLoadingOrders]=useState(mode==='online');
  const [confirmed,setConfirmed]=useState<Draft>();
  const [linkedOrder]=useState(()=>mode==='online'?(new URLSearchParams(window.location.search).get('reservation')??'').trim().slice(0,36):'');
  const selectedOrder=mode==='online'?(recovered??visibleDrafts.find(draft=>draft.status==='DRAFT')):undefined;
  const paidOrder=confirmed??(selectedOrder?.status==='PAID'?selectedOrder:undefined);
  const held = visibleDrafts.some(draft => draft.status === 'DRAFT');
  const counts=countDrafts(visibleDrafts),shownDrafts=mode==='pos'?filterDrafts(visibleDrafts,tab):selectedOrder?[selectedOrder]:[];
  const resolvedPending = pending?.id && pending.action !== 'create' ? visibleDrafts.find(draft => draft.id === pending.id && ['PAID','CANCELLED','EXPIRED'].includes(draft.status) && !(pending.action === 'cash' && draft.status === 'PAID')) : undefined;
  useEffect(()=>{if(!held)return;const timer=setInterval(()=>setNow(Date.now()),1000);return()=>clearInterval(timer);},[held]);
  useEffect(() => { onBlocked?.(!!pending || held || statusFailed); }, [pending, held, statusFailed, onBlocked]);
  function request(path: string, body?: unknown, key?: string) {
    return mode === 'pos' ? api(`/drafts${path}`, body, key) : marketplaceApi(`/api/v1/customer/checkout/drafts${path}`, body === undefined ? 'GET' : 'POST', body, key);
  }
  function requireDraftReceipt(value: Receipt | undefined, orderId: string | undefined): Receipt {
    if (!hasIssuedPosReceipt(value) || value.id !== orderId || value.branch_id !== account?.branchId)
      throw new Error('The response did not confirm the reserved sale receipt.');
    return value;
  }
  async function recoverReceipt(orderId: string, finalized: boolean) {
    setError('');
    try {
      const value = await api(`/receipts/${encodeURIComponent(orderId)}`);
      onReceipt?.(requireDraftReceipt(value, orderId), finalized);
    } catch {
      setError('Receipt unavailable. Retry receipt recovery without collecting another payment.');
    }
  }
  async function reload() {
    const version = ++generation.current;
    try {
      const value = await request(mode === 'pos' ? `?sessionId=${encodeURIComponent(session ?? '')}` : '');
      if (version === generation.current) setDrafts(Array.isArray(value) ? value : []);
      const reference=recovered?.id??linkedOrder;
      if(reference){const current=await request(`/${encodeURIComponent(reference)}`);if(version===generation.current)setRecovered(current);}
      if(version===generation.current)setStatusFailed(false);
    } catch { if (version === generation.current) {setStatusFailed(true);setError('Draft status unavailable. Displayed records are last known; reload or recover the reference before a new command. Saved retries were kept.');} }
    finally{if(version===generation.current)setLoadingOrders(false);}
  }
  useEffect(() => { void reload(); return () => { generation.current += 1; }; }, [mode, session]);
  async function run(attempt: Attempt) {
    if(attempt.needsDeliveryAddress&&!deliveryAddress.trim()){setError('Re-enter the original delivery address to submit this reservation.');return;}
    if(attempt.action==='create'&&!canCreate){setError('POS_SALE_CREATE permission is required to reserve a walk-in sale.');return;}
    if(attempt.action==='cancel'&&!canCancel){setError('POS_SALE_CANCEL permission is required to cancel a walk-in draft.');return;}
    if(attempt.action==='cash'&&!canCashTender){setError('POS_TENDER_CASH_RECORD permission is required to complete a reserved cash sale.');return;}
    try { sessionStorage.setItem(storageKey, JSON.stringify(attempt)); } catch { setError('Cannot save retry details. No request was submitted.'); return; }
    const wasPending = !!pending;
    generation.current += 1; setPending(attempt); onBlocked?.(true); setBusy(true); setError('');
    try {
      const suffix = attempt.action === 'create' ? '' : `/${attempt.id}/${attempt.action === 'cash' ? 'finalize-cash' : 'cancel'}`;
      const body=attempt.needsDeliveryAddress ? {...attempt.body as {expectedCartId:string},deliveryAddress:deliveryAddress.trim()} : attempt.body;
      const value = await request(suffix, body, attempt.key);
      if (attempt.action === 'cash') {
        const receipt = requireDraftReceipt(value, attempt.id);
        setRecovered(previous=>previous&&previous.id===attempt.id?{...previous,status:'PAID',expired:false,message:'Cash sale completed. Do not collect cash again.'}:previous);setDrafts(rows => rows.map(row => row.id === attempt.id ? { ...row, status: 'PAID', expired:false, message:'Cash sale completed. Do not collect cash again.' } : row)); onReceipt?.(receipt,true); setCashByDraft(values=>{const next={...values};delete next[attempt.id!];return next;}); }
      else {setRecovered(previous=>previous&&previous.id===value.id?value:previous);setDrafts(rows => [value, ...rows.filter(row => row.id !== value.id)]);}
      sessionStorage.removeItem(storageKey); setPending(undefined);
      if (mode === 'pos' && attempt.action === 'create') onDraftCreated?.();
      if(attempt.needsDeliveryAddress)setDeliveryAddress(''); setReasonByDraft(values=>{const next={...values};if(attempt.id)delete next[attempt.id];return next;}); onStockChange?.();
      await reload();
    } catch (e) {
      const status = e instanceof ApiError || e instanceof MarketplaceError ? e.status : undefined;
      if (!wasPending && status && [400,403,404,409].includes(status)) {
        sessionStorage.removeItem(storageKey); setPending(undefined);
        setError((mode==='online'&&e instanceof MarketplaceError)||(e instanceof ApiError&&e.code==='BUYER_DETAILS_REQUIRED') ? e.message : 'Request rejected. Check the open session, stock, prices, vendor stock location and permissions; resolve any existing draft first.');
        await reload();
      } else setError(mode==='online'?'The order status is uncertain. Retry the saved request before starting another order.':'Draft outcome is uncertain. Retry the same operation; do not collect cash again or create another draft.');
    } finally { setBusy(false); }
  }
  function create() { void run({ action: 'create', key: crypto.randomUUID(), ...(mode==='online'&&deliveryAddress.trim()?{needsDeliveryAddress:true}:{}), body: mode === 'pos' ? { sessionId: session, items, invoiceRequested, discounts,...(buyer?{buyer}:{}) } : { expectedCartId: cartId } }); }
  const DraftHeading = mode === 'pos' ? 'h3' : 'h2';
  const canEnterAddress=mode==='online'&&!cartLoading&&!loadingOrders&&!statusFailed&&!held&&Boolean(cartId)&&!linkedOrder;
  const recovery=<DraftReferenceRecovery mode={mode} requiredId={pending?.id} disabled={busy||paymentBusy}
    onRecovered={value=>{generation.current++;setRecovered(value);setStatusFailed(false);setError('');setNow(Date.now());}}/>;
  if(paidOrder)return <section aria-label="Order confirmation">
    <CheckoutSteps stage="Order Confirmation"/>
    <div className="payment-checkout">
      <h2 tabIndex={-1} ref={element=>element?.focus()}>Order confirmed</h2>
      <p>Order reference <strong>{paidOrder.id}</strong></p>
      <p>{paidOrder.vendorName} · {marketplaceMoney(paidOrder.total)}</p>
      <a href="/customer/purchases">View your purchases</a>
    </div>
  </section>;
  const addressField=<div><label htmlFor={deliveryAddressId}>Delivery address</label>
    <textarea id={deliveryAddressId} aria-describedby={deliveryAddressId+'-hint'} autoComplete="street-address" rows={3} maxLength={1000} disabled={busy||disabled}
      value={deliveryAddress} onChange={event=>setDeliveryAddress(event.target.value)}/>
    <small id={deliveryAddressId+'-hint'}>Put the postal code on the last line.</small>
  </div>;
  return <section id={mode === 'online' ? 'online-checkout' : 'reserved-pos-checkout'} aria-label={mode === 'pos' ? 'Reserved POS sales' : 'Reserved online drafts'}>
    {mode==='online'?<CheckoutSteps stage={selectedOrder?.status==='DRAFT'?'Payment':'Address'}/>:<>
      <h2>Reserve and complete a walk-in sale</h2>
      <p>Stock is held until the displayed expiry. A draft is unpaid. Check the tender balance before taking funds.</p>
    </>}
    {error && <p role="alert">{error}</p>}
    {mode==='online'&&(loadingOrders||cartLoading)&&<p role="status">Loading checkout…</p>}
    {canEnterAddress&&!pending&&<form className="payment-checkout checkout-address" onSubmit={event=>{event.preventDefault();if(!busy&&!disabled&&!paymentBusy)create();}}>
      <h2>Delivery address</h2>
      {cartSummary&&<p>{cartSummary.vendorName} · Estimated total {marketplaceMoney(cartSummary.total)}</p>}
      {addressField}
      <button type="submit" disabled={busy||disabled||paymentBusy}>Continue to payment</button>
    </form>}
    {mode==='online'&&pending?.needsDeliveryAddress&&<>
      {addressField}<p>Use the original delivery address when retrying.</p>
    </>}
    {mode==='online'&&!cartLoading&&!loadingOrders&&!selectedOrder&&!pending&&!cartId&&<p>Your cart is empty. <a href="/customer/cart">Return to cart</a></p>}
    {mode==='pos'&&canCreate&&<button disabled={busy||disabled||statusFailed||createDisabled||!!pending||held||!items.length} onClick={create}>Reserve walk-in sale without payment</button>}
    {mode==='pos'?<>
      <button disabled={busy||paymentBusy} onClick={()=>{setError('');void reload();}}>Reload reserved drafts</button>
      {recovery}
    </>:<details open={statusFailed||undefined}><summary>Find an existing order</summary>
      <button type="button" disabled={busy||paymentBusy||loadingOrders} onClick={()=>{setError('');void reload();}}>Refresh order status</button>
      {recovery}
    </details>}
    {pending && (pending.action==='create'?canCreate:pending.action==='cancel'?canCancel:canCashTender) && <button disabled={busy} onClick={() => void run(pending)}>Retry same draft operation</button>}
    {resolvedPending && <div><p>Server status is {resolvedPending.status}. Reconcile any cash already received before starting another sale. Paid sales require the return/refund workflow.</p><button disabled={busy} onClick={() => { sessionStorage.removeItem(storageKey); setPending(undefined); setError(''); }}>Acknowledge resolved draft status</button></div>}
    {mode==='pos'&&visibleDrafts.length>0&&<div className="held-tabs" role="tablist" aria-label="Held and completed bills" onKeyDown={event=>{const index=heldTabs.findIndex(item=>item.id===tab);if(event.key==='ArrowRight'||event.key==='ArrowLeft'){event.preventDefault();const next=heldTabs[(index+(event.key==='ArrowRight'?1:heldTabs.length-1))%heldTabs.length];setTab(next.id);document.getElementById(`held-tab-${next.id}`)?.focus();}}}>{heldTabs.map(item=><button type="button" role="tab" key={item.id} id={`held-tab-${item.id}`} aria-selected={tab===item.id} aria-controls="held-tab-panel" tabIndex={tab===item.id?0:-1} className={tab===item.id?'held-tab held-tab-active':'held-tab'} onClick={()=>setTab(item.id)}>{item.label} <span className="badge">{counts[item.id]}</span></button>)}</div>}
    {mode==='pos'&&visibleDrafts.length>0&&shownDrafts.length===0&&<p role="status">{tab==='held'?'No bills are on hold. Reserve a sale to hold it with its stock.':'No completed bills yet.'}</p>}
    <div id="held-tab-panel" role={mode==='pos'&&visibleDrafts.length>0?'tabpanel':undefined} aria-labelledby={mode==='pos'&&visibleDrafts.length>0?`held-tab-${tab}`:undefined}>
    {shownDrafts.map(draft => <section key={draft.id} aria-label={`Draft ${draft.id}`}>
      <DraftHeading>{mode==='online'?'Order summary':draft.vendorName+' · '+draft.status}</DraftHeading><p>{mode==='online'?draft.vendorName+' · ':''}Reference {draft.id} · {draft.status==='DRAFT'&&'Held until '+new Date(draft.expiresAt).toLocaleString()+' · '}Total {mode==='online'?marketplaceMoney(draft.total):Number(draft.total).toFixed(2)}</p>{mode==='pos'&&draft.status==='DRAFT'&&<p className="hold-timer" role="timer" aria-label="Time left on hold">Time left on hold: {formatTimeLeft(Date.parse(draft.expiresAt)-now)}</p>}
      <ul>{draft.items.map(line => <li key={`product-${line.productId}`}>{line.name} × {line.quantity}: {Number(line.total).toFixed(2)} (tax {Number(line.tax).toFixed(2)}){Number(line.discount??0)>0&&<> · Discount {Number(line.discount).toFixed(2)}</>}{line.description&&<div className="line-description">{line.description}</div>}</li>)}
        {(draft.packages??[]).map(line=><li key={`package-${line.packageId}`}><strong>Solar Package · {line.name}</strong> × {line.quantity}: {Number(line.total).toFixed(2)} (tax {Number(line.tax).toFixed(2)}) · {line.systemType.replaceAll('_',' ')} · {line.systemCapacityKw} kW</li>)}</ul>{mode==='pos'&&<p>{draft.message}</p>}
      {draft.status==='DRAFT'&&(draft.expired||Date.parse(draft.expiresAt)<=now)&&<p role="status">{mode==='online'?'The reservation expired. Check payment status before returning to your cart.':'Reservation time elapsed. Reload the saved tender balance before taking funds. Unpaid bills must be cancelled; partially paid bills require reconciliation.'}</p>}
      {mode==='pos'&&draft.status==='DRAFT'&&draft.sessionId!==session&&<p>Reserved under another cashier session. It cannot be paid from the current session; cancel it if appropriate.</p>}
      {mode==='pos'&&draft.status==='DRAFT'&&<WalkInCustomer orderId={draft.id} disabled={busy||disabled||paymentBusy||draft.expired}/>}
      {mode==='online'&&['CANCELLED','EXPIRED'].includes(draft.status)&&<p>This order is {draft.status.toLowerCase()}. <a href="/customer/cart">Return to cart</a></p>}
      {draft.status === 'DRAFT' && <fieldset disabled={paymentBusy}>
        {mode==='online'&&<details><summary>Cancel this order</summary>
          <label>Cancellation reason<input maxLength={250} disabled={busy||disabled||!!pending}
            value={reasonByDraft[draft.id]??''} onChange={event=>setReasonByDraft(values=>({...values,[draft.id]:event.target.value}))}/></label>
          <button type="button" disabled={busy||disabled||statusFailed||!!pending||!(reasonByDraft[draft.id]??'').trim()}
            onClick={()=>void run({action:'cancel',id:draft.id,body:{reason:(reasonByDraft[draft.id]??'').trim()}})}>Cancel order</button>
        </details>}
        {mode==='pos'&&canCancel&&<label>Cancellation reason <input maxLength={250} disabled={busy||disabled||!!pending} value={reasonByDraft[draft.id]??''} onChange={event=>setReasonByDraft(values=>({...values,[draft.id]:event.target.value}))}/></label>}
        {mode==='pos'&&!draft.exchangeReturnId&&canCashTender&&<CashTender amountDue={draft.total} cash={cashByDraft[draft.id]??''} onCash={value=>setCashByDraft(values=>({...values,[draft.id]:value}))} eligible={canTenderReservation(draft,session,now)} locked={busy||disabled||statusFailed||!!pending||!canTenderReservation(draft,session,now)} label="Cash received for reserved sale"/>}
        {mode==='pos'&&canCancel&&<button disabled={busy || disabled || statusFailed || !!pending || !(reasonByDraft[draft.id]??'').trim()} onClick={() => void run({ action: 'cancel', id: draft.id, body: { reason: (reasonByDraft[draft.id]??'').trim() } })}>Cancel draft {draft.id}</button>}
        {mode === 'pos' && !draft.exchangeReturnId && canCashTender && <button disabled={busy || disabled || statusFailed || !!pending || !canTenderReservation(draft,session,now)||assessCash(cashByDraft[draft.id]??'',draft.total).status!=='ready'} onClick={() => void run({ action: 'cash', id: draft.id, body: { cashReceived: cashByDraft[draft.id]??'' } })}>Complete reserved cash sale</button>}
        {mode==='pos'?(draft.exchangeReturnId?<p>Exchange hold for return {draft.exchangeReturnId}. Ordinary sale payments are disabled.</p>:canExternalTender||canCashTender?<SplitTenderCheckout orderId={draft.id} reservationExpired={draft.expired||Date.parse(draft.expiresAt)<=now} disabled={busy||disabled||statusFailed||!!pending||!Number.isFinite(Date.parse(draft.expiresAt))||draft.sessionId!==session} onBusyChange={setPaymentBusy} onComplete={()=>{void (async()=>{onStockChange?.();onPaymentComplete?.();await reload();await recoverReceipt(draft.id,true);})();}}/>:<p role="status">No cash or external tender permission is assigned for this reserved sale.</p>):<PaymentCheckout key={draft.id} orderId={draft.id} disabled={busy||disabled||statusFailed||!!pending||draft.expired||Date.parse(draft.expiresAt)<=now} onBusyChange={setPaymentBusy} onComplete={()=>{setConfirmed({...draft,status:'PAID'});navigateTo(customerReservationPath(draft.id),'replace');onStockChange?.();onPaymentComplete?.();}}/>}
      </fieldset>}
      {mode === 'pos' && canViewReceipt && draft.status === 'PAID' && <button disabled={busy||disabled} onClick={() => void recoverReceipt(draft.id,false)}>Recover sale receipt</button>}
    </section>)}
    </div>
  </section>;
}
