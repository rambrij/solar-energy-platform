import {useEffect,useRef,useState} from 'react';
import {marketplaceApi} from './marketplaceApi';
import {marketplaceMoney} from './marketplaceMoney';
type Payment={orderId:string;attemptId:string|null;state:string;amount:number;orderTotal:number;paymentAvailable:boolean;checkoutUrl:string|null;paymentMode?:string;message?:string};
type Props={orderId:string;disabled?:boolean;onComplete:()=>void;onBusyChange:(busy:boolean)=>void};
export default function PaymentCheckout({orderId,disabled=false,onComplete,onBusyChange}:Props){
 const [payment,setPayment]=useState<Payment>(),[busy,setBusy]=useState(false),[error,setError]=useState(''),[uncertain,setUncertain]=useState(false);
 const generation=useRef(0);
 useEffect(()=>{void request('status');return()=>{generation.current++;};},[orderId]);
 const base=`/drafts/${encodeURIComponent(orderId)}/payment`;
 async function readPayment(suffix:string,body?:{method:string}|{attemptId:string}):Promise<Payment>{
  const value:Payment=await marketplaceApi('/api/v1/customer/checkout'+base+suffix,body===undefined?'GET':'POST',body);
  if(value.orderId!==orderId)throw Error('Payment order mismatch');
  return value;
 }
 async function request(action:'status'|'UPI'|'CARD'|'confirm'){
  const current=++generation.current;
  setBusy(true);onBusyChange(true);setError('');
  try{
   const paying=action==='UPI'||action==='CARD';
   const attemptId=payment?.attemptId;
   if(action==='confirm'&&!attemptId)return;
   const body=paying?{method:action}:attemptId&&action==='confirm'?{attemptId}:undefined;
   let value=await readPayment(action==='confirm'?'/confirm':'',body);
   if(current!==generation.current)return;
   if(paying&&value.state==='PENDING'&&value.attemptId&&!value.checkoutUrl)
    value=await readPayment('/confirm',{attemptId:value.attemptId});
   if(current!==generation.current)return;
   setPayment(value);setUncertain(false);
   if(value.state==='CONFIRMED'){onBusyChange(false);onComplete();}
  }catch{if(current===generation.current){setUncertain(true);setError('Payment status could not be verified. Check the status before trying again.');}}
  finally{if(current===generation.current){setBusy(false);onBusyChange(false);}}
 }
 const canStart=!!payment?.paymentAvailable&&!uncertain&&['NOT_STARTED','FAILED'].includes(payment.state);
 return <section className="payment-checkout" aria-label={`Payment for ${orderId}`} aria-busy={busy}>
  <h3>Payment</h3>
  {busy&&!payment&&<p role="status">Loading payment options…</p>}
  {payment?.paymentMode==='MOCK'&&<p role="status" className="payment-note">System simulation — this updates your order and vendor records, but no real funds are collected.</p>}
  {error&&<p role="alert">{error}</p>}
  {payment&&!payment.paymentAvailable&&payment.state!=='PENDING'&&payment.state!=='CONFIRMED'&&<p>Payment is currently unavailable for this order.</p>}
  {canStart&&<div className="payment-actions">
    <button disabled={busy||disabled} onClick={()=>void request('UPI')}>{payment.state==='FAILED'?'Retry with':'Pay with'} UPI</button>
    <button disabled={busy||disabled} onClick={()=>void request('CARD')}>{payment.state==='FAILED'?'Retry with':'Pay with'} card</button>
  </div>}
  {!uncertain&&payment?.state==='PENDING'&&<>
    <p role="status">Payment pending · {marketplaceMoney(payment.amount)}</p>
    {payment.checkoutUrl&&!disabled&&<p><a href={payment.checkoutUrl} target="_blank" rel="noopener noreferrer">Continue to payment provider</a></p>}
    <button disabled={busy||disabled||!payment.attemptId} onClick={()=>void request('confirm')}>Check payment outcome</button>
  </>}
  {payment?.state==='FAILED'&&<p role="status">Payment was declined. Your order is still unpaid.</p>}
  {(uncertain||(payment&&(!payment.paymentAvailable||disabled)))&&
    <button type="button" className="secondary" disabled={busy} onClick={()=>void request('status')}>Refresh payment status</button>}
 </section>;
}
