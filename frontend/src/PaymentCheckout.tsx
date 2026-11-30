import {useEffect,useRef,useState} from 'react';
import {marketplaceApi} from './marketplaceApi';
type Payment={orderId:string;attemptId:string|null;method:string|null;state:string;amount:number;merchantAccount:string|null;mockEnabled:boolean;message:string;terminalEnabled?:boolean;orderStatus?:string;cashier?:string;reference?:string;paymentMode?:string;paymentAvailable:boolean;orderTotal:number;checkoutUrl:string|null};
type Props={orderId:string;disabled?:boolean;onComplete:()=>void;onBusyChange:(busy:boolean)=>void};
export default function PaymentCheckout({orderId,disabled=false,onComplete,onBusyChange}:Props){
 const [payment,setPayment]=useState<Payment>(),[busy,setBusy]=useState(false),[error,setError]=useState(''),[uncertain,setUncertain]=useState(false);
 const alive=useRef(true);
 useEffect(()=>{alive.current=true;return()=>{alive.current=false;};},[]);
 const base=`/drafts/${encodeURIComponent(orderId)}/payment`;
 async function request(action:'status'|'UPI'|'CARD'|'confirm'){
  setBusy(true);onBusyChange(true);setError('');
  try{
   const suffix=action==='confirm'?'/confirm':'';
   const body=action==='status'?undefined:action==='confirm'?{attemptId:payment?.attemptId}:{method:action};
   const value:Payment=await marketplaceApi('/api/v1/customer/checkout'+base+suffix,body===undefined?'GET':'POST',body);
   if(!alive.current)return;
   if(value.orderId!==orderId)throw Error('Payment order mismatch');
   setPayment(value);setUncertain(false);
   if(value.state==='CONFIRMED')onComplete();
  }catch{if(alive.current){setUncertain(true);setError('Payment outcome was not confirmed. Check payment status before another action. Do not collect payment again.');}}
  finally{if(alive.current){setBusy(false);onBusyChange(false);}}
 }
 const canStart=!!payment?.paymentAvailable&&!uncertain&&['NOT_STARTED','FAILED'].includes(payment.state);
 return <section className="payment-checkout" aria-label={`Payment for ${orderId}`} aria-busy={busy}>
  <h3>Pay your vendor</h3><p>Payment belongs to this reserved order and vendor. A reservation alone is unpaid.</p>
  {error&&<p role="alert">{error}</p>}
  <button className="secondary" disabled={busy} onClick={()=>void request('status')}>Check payment options / status</button>
  {payment&&<><p role="status">{payment.state} · {Number(payment.amount).toFixed(2)}</p><p>{payment.message}</p>
   {payment.paymentMode==='MOCK'&&<p className="simulation-notice"><strong>MOCK PAYMENT — no real money moves.</strong> This is a local/test simulation only.</p>}
   {payment.merchantAccount&&<p>Vendor account: {payment.merchantAccount} · Payment reference: {payment.attemptId}</p>}
   {payment.checkoutUrl&&<p><a href={payment.checkoutUrl} target="_blank" rel="noopener noreferrer">Continue to secure payment provider</a></p>}
   {canStart&&<div className="payment-actions"><button disabled={busy||disabled} onClick={()=>void request('UPI')}>{payment.state==='FAILED'?'Retry':'Start'} {payment.mockEnabled?'test ':''}UPI payment</button><button disabled={busy||disabled} onClick={()=>void request('CARD')}>{payment.state==='FAILED'?'Retry':'Start'} {payment.mockEnabled?'test ':''}card payment</button></div>}
   {payment.state==='PENDING'&&!uncertain&&<button disabled={busy||disabled} onClick={()=>void request('confirm')}>{payment.mockEnabled?'Resolve mock payment outcome':'Check payment outcome'}</button>}
   {payment.state==='FAILED'&&<p role="status">Payment was declined. The order remains unpaid. You can retry after checking the result; no receipt was issued.</p>}
   {payment.state==='CONFIRMED'&&<p>{payment.mockEnabled?'Mock order completed. No funds were collected.':'Payment confirmed by the live provider.'} View the saved order or receipt.</p>}
  </>}
 </section>;
}
