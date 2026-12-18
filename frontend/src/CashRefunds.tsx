import { useEffect, useState } from 'react';
import { api, ApiError } from './api';
import RefundJournal from './RefundJournal';
import ExchangeEstimate from './ExchangeEstimate';
import {useSession} from './session';
import type { Receipt } from './types';
export const refundStorageKey = 'pos-cash-refund-attempt-v1';
type Line = {productId:number;name:string;quantity:number;net:number;tax:number;amount:number};
type Quote = {returnId:string;orderId:string;originalReceipt:string;sessionId:string;amount:number;drawerCash:number;enoughCash:boolean;quoteHash:string;items:Line[];message:string};
export type CashRefundView = {id:string;returnId:string;orderId:string;originalReceipt:string;branchId:string;cashier:string;sessionId:string;amount:number;reason:string;paidAt:string;method:string;status:string;copy:boolean;items:Line[]};
type Attempt = {key:string;quote?:Pick<Quote,'orderId'|'originalReceipt'|'amount'>;body:{returnId:string;sessionId:string;reason:string;quoteHash:string;confirmation:string};safeToDiscard:boolean};
function recordedRefund(value: CashRefundView | null | undefined, returnId: string, attempt?: Attempt): value is CashRefundView {
 if(!value?.id||value.copy!==false||value.returnId!==returnId||!value.orderId||!value.originalReceipt||
    !Number.isFinite(value.amount)||value.amount<=0||!Array.isArray(value.items))return false;
 const cash=value.status==='PAID'&&value.method==='CASH';
 const mock=value.status==='MOCK_REFUNDED'&&['UPI','CARD'].includes(value.method);
 if(!cash&&!mock)return false;
 if(!attempt)return true;
 const expected=attempt.quote;
 return value.sessionId===attempt.body.sessionId&&value.reason===attempt.body.reason&&
   (attempt.body.confirmation==='SIMULATE_ORIGINAL_TENDER'?mock:cash)&&
   (!expected||(value.orderId===expected.orderId&&value.originalReceipt===expected.originalReceipt&&value.amount===expected.amount));
}
type Props = {session:string;sessionState:string;disabled:boolean;onPendingChange:(value:boolean)=>void;onBusyChange:(value:boolean)=>void;onRecorded:(value:CashRefundView)=>void;onExchangeReceipt?:(receipt:Receipt)=>void};
const money=(value:number)=>Number(value).toFixed(2);
export default function CashRefunds({session,sessionState,disabled,onPendingChange,onBusyChange,onRecorded,onExchangeReceipt}:Props){
 const {account}=useSession();
 const permissions=account?.permissions??[];
 const canView=permissions.includes('POS_REFUND_VIEW');
 const [simulate,setSimulate]=useState(false);
 const canVerify=permissions.includes('POS_TENDER_MANUAL_VERIFY');
 const canCancelSale=permissions.includes('POS_SALE_CANCEL');
 const canEstimate=permissions.includes('POS_SALE_CREATE');
 const [estimateOpen,setEstimateOpen]=useState(false);
 const canPay=permissions.includes('POS_REFUND_APPROVE')&&permissions.includes('POS_REFUND_CASH_RECORD');
 const [saved]=useState(()=>{try{const raw=sessionStorage.getItem(refundStorageKey);if(!raw)return {attempt:undefined,corrupt:false};const value=JSON.parse(raw) as Attempt;if(!value?.key||!value.body?.returnId||!value.body.sessionId||!value.body.reason||!value.body.quoteHash||!['CASH_HANDED_TO_BUYER','SIMULATE_ORIGINAL_TENDER'].includes(value.body.confirmation))return {attempt:undefined,corrupt:true};return {attempt:value,corrupt:false};}catch{return {attempt:undefined,corrupt:true};}});
 const [pending,setPending]=useState<Attempt|undefined>(saved.attempt),[corrupt,setCorrupt]=useState(saved.corrupt);
 const [returned,setReturned]=useState(pending?.body.returnId??''),[reason,setReason]=useState(''),[confirmed,setConfirmed]=useState(false),[noCash,setNoCash]=useState(false);

 const [quote,setQuote]=useState<Quote>(),[recovered,setRecovered]=useState<CashRefundView>(),[error,setError]=useState(''),[busy,setBusy]=useState(false);
 useEffect(()=>{onPendingChange(!!pending||corrupt);},[pending,corrupt,onPendingChange]);
 const locked=disabled||busy||!!pending||corrupt;
 const pendingMock=pending?.body.confirmation==='SIMULATE_ORIGINAL_TENDER';
 function save(attempt:Attempt){sessionStorage.setItem(refundStorageKey,JSON.stringify(attempt));setPending(attempt);onPendingChange(true);}
 function clear(){sessionStorage.removeItem(refundStorageKey);setPending(undefined);setCorrupt(false);onPendingChange(false);setQuote(undefined);setConfirmed(false);setNoCash(false);}
 async function load(recover:boolean){
  if(recover&&!canView){setError('POS_REFUND_VIEW permission is required to recover a paid refund.');return;}
  setBusy(true);onBusyChange(true);setError('');setQuote(undefined);setRecovered(undefined);setConfirmed(false);setEstimateOpen(false);
  try{
   const returnId=pending?.body.returnId??returned.trim();
   if(recover){
    const result=await api(`/refunds/return/${encodeURIComponent(returnId)}`);
    if(!recordedRefund(result,returnId,pending))throw new Error('Refund record does not match this request.');
    setRecovered(result);
   }else{
    const result:Quote=await api(`/refunds/quote/${encodeURIComponent(returnId)}?sessionId=${encodeURIComponent(session)}${simulate?'&simulated=true':''}`);
    if(result?.returnId!==returnId||result.sessionId!==session||!result.originalReceipt||!result.orderId||
       !Number.isFinite(result.amount)||result.amount<=0||!Array.isArray(result.items)||!/^[0-9a-f]{64}$/.test(result.quoteHash))
     throw new Error('Refund quote does not match this return and paying session.');
    setQuote(result);
   }
  }
  catch(e){setError((e as Error).message+' Check permissions, inspected return, branch policy and paying session. No cash was recorded by this lookup.');}
  finally{setBusy(false);onBusyChange(false);}
 }
 async function pay(){
  const mock=pending?pendingMock:simulate;
  if(!canPay||(mock&&!canVerify)){setError('POS_REFUND_APPROVE and POS_REFUND_CASH_RECORD permissions are required to pay or retry a cash refund.');return;}
  if(busy||(!pending&&(!quote||quote.sessionId!==session||sessionState!=='OPEN')))return;
  const attempt:Attempt=pending??{key:crypto.randomUUID(),quote:{orderId:quote!.orderId,originalReceipt:quote!.originalReceipt,amount:quote!.amount},body:{returnId:quote!.returnId,sessionId:quote!.sessionId,reason:reason.trim(),quoteHash:quote!.quoteHash,confirmation:mock?'SIMULATE_ORIGINAL_TENDER':'CASH_HANDED_TO_BUYER'},safeToDiscard:false};
  const wasSafe=!pending||pending.safeToDiscard;
  try{save({...attempt,safeToDiscard:false});}catch{setError('Cannot save retry details. No refund was submitted.');return;}
  setBusy(true);onBusyChange(true);setError('');setRecovered(undefined);
  try{const result:CashRefundView=await api('/refunds',attempt.body,attempt.key);if(!recordedRefund(result,attempt.body.returnId,attempt))throw new Error('Refund acknowledgement does not match the saved request.');clear();onRecorded(result);setReason('');}
  catch(e){const definite=e instanceof ApiError&&[400,403,404,409].includes(e.status);if(definite&&wasSafe){try{save({...attempt,safeToDiscard:true});}catch{/* Keep the persisted uncertain attempt. */}}
   setError((e as Error).message+(mock?' No physical funds should move. Retry uses the same simulation command.':' Reconcile the cash handover. Retry uses the exact saved command; do not hand cash over again.'));}
  finally{setBusy(false);onBusyChange(false);}
 }
 return <section id="cash-refunds" aria-label="Cash refunds" className="cash-refunds"><div className="section-heading"><h2>Cash refunds</h2><span className="badge">Independent supervisor</span></div>
  <p>For inspected POS returns only. Branch policy must enable cash refunds. Tax-invoice refunds require credit notes and are blocked. Use your own funded open register.</p>
  {error&&<p role="alert">{error}</p>}{corrupt&&<p role="alert">Saved cash handover details cannot be read. Other cash operations stay locked. Enter the original return reference, recover its paid refund and reconcile cash before acknowledging. If no paid record exists, ask the supervisor to reconcile the journal before clearing browser storage.</p>}
  <label>Inspected return ID<input maxLength={36} value={returned} disabled={disabled||busy||!!pending} onChange={e=>{setReturned(e.target.value);setQuote(undefined);setRecovered(undefined);setConfirmed(false);}}/></label>
  {canPay&&canVerify&&!pending&&<label className="checkbox-label"><input type="checkbox" checked={simulate} disabled={locked} onChange={event=>{setSimulate(event.target.checked);setQuote(undefined);setConfirmed(false);}}/>Simulate refund to the original UPI or card tender</label>}
  <div className="refund-actions">{canPay&&<button disabled={locked||!returned.trim()||!session||sessionState!=='OPEN'} onClick={()=>void load(false)}>{simulate?'Calculate mock original-tender refund':'Calculate cash refund'}</button>}{canView&&<button className="secondary" disabled={busy||(!pending&&disabled)||(!pending&&!returned.trim())} onClick={()=>void load(true)}>Recover paid refund</button>}</div>
  {canPay&&quote&&!pending&&quote.sessionId===session&&sessionState==='OPEN'&&<div className="refund-quote"><h3>Review original receipt {quote.originalReceipt}</h3><ul>{quote.items.map(line=><li key={line.productId}>{line.name} × {line.quantity} · Net {money(line.net)} · Tax {money(line.tax)} · Refund {money(line.amount)}</li>)}</ul><p className="refund-total">Refund {money(quote.amount)}{!simulate&&' · Drawer '+money(quote.drawerCash)}</p><p>{quote.message}</p>{!quote.enoughCash&&<p role="alert">Insufficient paying drawer cash.</p>}{canEstimate&&<button type="button" className="secondary" disabled={locked} aria-expanded={estimateOpen} onClick={()=>{setEstimateOpen(value=>!value);setConfirmed(false);}}>{estimateOpen?'Back to refund':'Estimate a replacement exchange'}</button>}
  {estimateOpen&&canEstimate?<ExchangeEstimate key={quote.quoteHash} returnId={quote.returnId} sessionId={session} simulated={simulate} disabled={locked} canReserve={canCancelSale} onReceipt={permissions.includes('POS_RECEIPT_VIEW')?onExchangeReceipt:undefined}/>:<>
  <label>Cash refund reason<input maxLength={250} value={reason} disabled={locked} onChange={e=>setReason(e.target.value)}/></label><label className="checkbox-label"><input type="checkbox" checked={confirmed} disabled={locked} onChange={e=>setConfirmed(e.target.checked)}/>{simulate?'I approve this simulation. No funds will move.':'I independently approve this amount and confirm cash was handed to the buyer once.'}</label><button disabled={locked||!quote.enoughCash||!reason.trim()||!confirmed} onClick={()=>void pay()}>{simulate?'Record mock original-tender refund':'Approve & record cash handover'}</button></>}</div>}
  {pending&&<div className="refund-recovery"><h3>{pending.body.confirmation==='SIMULATE_ORIGINAL_TENDER'?'Resolve saved mock refund':'Resolve saved cash handover'}</h3><p>Return {pending.body.returnId} · Paying session {pending.body.sessionId}. {pendingMock?'No funds should move while the simulation result is reconciled.':'Other cash operations stay locked. Do not hand cash over twice.'}</p>{canPay&&(!pendingMock||canVerify)&&<button disabled={busy} onClick={()=>void pay()}>{pending.body.confirmation==='SIMULATE_ORIGINAL_TENDER'?'Retry same mock refund':'Retry same cash refund'}</button>}{pending.safeToDiscard&&<><label className="checkbox-label"><input type="checkbox" checked={noCash} disabled={busy} onChange={e=>setNoCash(e.target.checked)}/>{pendingMock?'I reconciled the rejected simulation.':'I reconciled the rejection and no cash was handed over.'}</label><button className="secondary" disabled={busy||!noCash} onClick={()=>{clear();setError('');}}>Discard rejected refund attempt</button></>}</div>}
  <RefundJournal disabled={busy||disabled} requiredReturnId={pending?.body.returnId} onRecovered={row=>{if(!recordedRefund(row,pending?.body.returnId??row.returnId,pending)){setError('Refund record does not match the saved request.');return;}setRecovered(row);setQuote(undefined);if(!pending)setReturned(row.returnId);}}/>
  {canView&&recovered&&<div className="refund-recovery"><p>Recorded {recovered.status==='MOCK_REFUNDED'?'MOCK':'PAID'} refund {recovered.id}: {money(recovered.amount)}. {recovered.status==='MOCK_REFUNDED'?'Simulation only. No funds moved.':'Reconcile this record with the physical cash handover; do not pay again.'}</p><button disabled={busy||(!pending&&disabled)} onClick={()=>{if(!recordedRefund(recovered,pending?.body.returnId??returned.trim(),pending)){setError('Refund record does not match the saved request.');return;}clear();onRecorded(recovered);setRecovered(undefined);}}>{recovered.status==='MOCK_REFUNDED'?'Acknowledge mock refund':'Acknowledge recorded refund & cash reconciliation'}</button></div>}
 </section>;
}
