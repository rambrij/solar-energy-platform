import {useRef,useEffect,useState} from 'react';
import {api,ApiError} from './api';
import {containsPaymentCredential,isOpaquePaymentReference} from './paymentCredentialGuard';
type Tender={orderId:string;orderStatus?:string;attemptId:string;method:string;state:string;amount:number;merchantAccount:string;cashier:string;reviewedBy?:string;reviewedAt?:string;evidenceReference?:string;reference?:string;reviewReason?:string;currency?:string};
type Command={id:string;body:{attemptId:string;decision:string;reference:string;evidence:string;reason:string}};
const storageKey='pos-terminal-review-v1';
function safeReview(body: Command['body'] | undefined) {
 return !!body && typeof body.reference==='string' && typeof body.evidence==='string' && typeof body.reason==='string'
  && isOpaquePaymentReference(body.reference,80) && isOpaquePaymentReference(body.evidence,100)
  && !!body.reason.trim() && body.reason.length<=250 && !/[\x00-\x1f\x7f-\x9f]/.test(body.reason)
  && !containsPaymentCredential(body.reason);
}
export default function TerminalTenderReview({onResolved}:{onResolved:()=>void}){
 const [rows,setRows]=useState<Tender[]>([]),[selected,setSelected]=useState<Tender>(),[lookup,setLookup]=useState(''),[attemptLookup,setAttemptLookup]=useState(''),[decision,setDecision]=useState(''),[reference,setReference]=useState(''),[evidence,setEvidence]=useState(''),[reason,setReason]=useState(''),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 const [pending,setPending]=useState<Command|undefined>(()=>{try{const saved=JSON.parse(sessionStorage.getItem(storageKey)??'null') as Command|null;return safeReview(saved?.body)?saved??undefined:undefined;}catch{return undefined;}});
 const alive=useRef(true);useEffect(()=>{alive.current=true;return()=>{alive.current=false;};},[]);
 useEffect(()=>{
  try{
   const saved=sessionStorage.getItem(storageKey);
   if(saved && !safeReview(JSON.parse(saved)?.body))sessionStorage.removeItem(storageKey);
  }catch{try{sessionStorage.removeItem(storageKey);}catch{/* Storage is unavailable. */}}
 },[]);
 function choose(tender:Tender){setSelected(tender);setDecision('');setReference('');setEvidence('');setReason('');setNotice('');}
 async function load(id?:string,attemptId?:string){if([id,attemptId].some(value=>value&&!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value)&&containsPaymentCredential(value))){setError('Use the POS order and attempt references.');return;}setBusy(true);setError('');try{const result=await api(id?`/payments/review/${encodeURIComponent(id)}${attemptId?`?attemptId=${encodeURIComponent(attemptId)}`:''}`:'/payments/awaiting-review');if(!alive.current)return;if(id)choose(result);else setRows(result);}catch{if(alive.current)setError('Terminal review unavailable. Check your supervisor permission, branch and connection.');}finally{if(alive.current)setBusy(false);}}
 async function submit(command:Command){
  if(!safeReview(command.body)){
   setReference('');setEvidence('');setReason('');
   setError('Use opaque terminal references and a reason without payment credentials.');
   return;
  }
  try{sessionStorage.setItem(storageKey,JSON.stringify(command));}catch{setError('Could not save retry details. No verification was submitted.');return;}
  const retry=!!pending;setPending(command);setBusy(true);setError('');
  try{const result:Tender=await api(`/payments/review/${encodeURIComponent(command.id)}`,command.body);if(!alive.current)return;if(result.orderId!==command.id||result.attemptId!==command.body.attemptId||result.state!==(command.body.decision==="CONFIRM"?"CONFIRMED":"FAILED"))throw Error("Verification not confirmed");sessionStorage.removeItem(storageKey);setPending(undefined);setSelected(undefined);setRows(values=>values.filter(item=>item.orderId!==command.id));setNotice(`${result.state} · Order ${result.orderId}. ${result.state==='CONFIRMED'?(result.orderStatus==='PAID'?'Sale completed once.':'Evidence saved. Sale remains unpaid until the full bill is confirmed and finalization succeeds; do not charge again.'):'Failed tender recorded. Check the sale balance before releasing stock or collecting another payment.'}`);onResolved();}
  catch(e){if(alive.current){if(!retry&&e instanceof ApiError&&[400,403,404,409].includes(e.status)){sessionStorage.removeItem(storageKey);setPending(undefined);setError('Verification rejected. Check independent reviewer, evidence, session and current order status.');}else setError('Verification outcome is uncertain. Retry the saved decision unchanged; do not collect or refund funds again.');}}
  finally{if(alive.current)setBusy(false);}
 }
 return <section id="terminal-tender-review" className="terminal-tender-review" aria-label="Supervisor terminal verification" aria-busy={busy}>
  <h2>Supervisor terminal verification</h2><p>Independently verify the original vendor account, amount and external terminal result. You must be a different employee from the initiating cashier. Enter opaque evidence references; never enter card numbers, PINs or security codes.</p>
  {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
  <button disabled={busy||!!pending} onClick={()=>void load()}>Load unresolved terminal tenders</button><p>Shows the oldest 20 unresolved tenders in your assigned outlet. Use the order reference to recover another tender.</p>
  <form onSubmit={event=>{event.preventDefault();void load(lookup.trim(),attemptLookup.trim());}}><label>Terminal order reference<input maxLength={36} value={lookup} disabled={busy||!!pending} onChange={event=>setLookup(event.target.value)}/></label><label>Terminal attempt reference (optional)<input maxLength={36} value={attemptLookup} disabled={busy||!!pending} onChange={event=>setAttemptLookup(event.target.value)}/></label><button disabled={busy||!!pending||!lookup.trim()}>Find terminal tender</button></form>
  <ul>{rows.map(tender=><li key={tender.orderId}>{tender.method} · {tender.state} · {Number(tender.amount).toFixed(2)} · Cashier {tender.cashier}<button disabled={busy||!!pending} onClick={()=>void load(tender.orderId)}>Review tender {tender.orderId}</button></li>)}</ul>
  {pending&&<div><p>Saved verification for {pending.id}: {pending.body.decision}. The same evidence and decision will be retried.</p><button disabled={busy} onClick={()=>void submit(pending)}>Retry same terminal verification</button></div>}
  {selected&&<form onSubmit={event=>{event.preventDefault();void submit({id:selected.orderId,body:{attemptId:selected.attemptId,decision,reference:reference.trim(),evidence:evidence.trim(),reason:reason.trim()}});}}><h3>{selected.orderId}</h3><p>{selected.method} · {selected.state} · {Number(selected.amount).toFixed(2)} {selected.currency??'Currency unavailable'} · Vendor account {selected.merchantAccount} · Cashier {selected.cashier}</p>{selected.reviewedBy&&<p>Verified by {selected.reviewedBy} · {selected.reviewedAt} · Evidence {selected.evidenceReference} · Result {selected.reference} · Reason {selected.reviewReason}</p>}<fieldset disabled={busy||!!pending||!["PENDING_VERIFICATION","UNKNOWN_RECONCILIATION_REQUIRED"].includes(selected.state)}>
   <label>Verified outcome<select value={decision} onChange={event=>setDecision(event.target.value)}><option value="">Choose after checking external evidence</option><option value="CONFIRM">Confirmed — vendor received the full amount</option><option value="FAIL">Failed — independently verified no funds received</option></select></label>
   <label>Provider / terminal result reference<input maxLength={80} value={reference} onChange={event=>setReference(event.target.value)}/></label><label>Independent evidence reference<input maxLength={100} value={evidence} onChange={event=>setEvidence(event.target.value)}/></label><label>Verification reason<input maxLength={250} value={reason} onChange={event=>setReason(event.target.value)}/></label>
   <button disabled={!decision||reference.trim().length<4||evidence.trim().length<4||!reason.trim()}>Submit independent verification</button>
  </fieldset></form>}
 </section>;
}
