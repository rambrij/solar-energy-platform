import {useEffect,useRef,useState} from 'react';
import {api,ApiError} from './api';
type Filters={from:string;to:string;reference:string};
type Shift={id:string;registerId:number;openingFloat:number;expectedCash:number|null;countedCash:number|null;variance:number|null;closedAt:string};
type History={branchId:number;from:string;to:string;reference:string;page:number;size:number;totalElements:number;totalPages:number;items:Shift[]};
type ReopenAttempt={reference:string;openingFloat:string;reason:string;requestId:string};
type DrawerReview={cashier:string;registerId:number;drawer:{sessionId:string;state:string;openingFloat:number;expectedCash:number;countedCash:number|null;variance:number|null}};
const initial:Filters={from:'',to:'',reference:''};
const money=(value:number|null)=>value===null?'Not recorded':Number(value).toFixed(2);
export default function ShiftHistory({disabled=false,revision='',reopenStorageKey,canReviewDrawer=false}:{disabled?:boolean;revision?:string;reopenStorageKey?:string;canReviewDrawer?:boolean}){
 const [reopening,setReopening]=useState(false),[reopenError,setReopenError]=useState(''),[reopened,setReopened]=useState('');
 const [attempt,setAttempt]=useState<ReopenAttempt|undefined>(()=>{try{return reopenStorageKey ? JSON.parse(sessionStorage.getItem(reopenStorageKey)??'null') : undefined;}catch{return undefined;}});
 async function reopen(event:React.FormEvent<HTMLFormElement>){
  event.preventDefault();
  if(!reopenStorageKey||reopening||disabled)return;
  const form=new FormData(event.currentTarget);
  const command=attempt??{reference:String(form.get('closedShift')??'').trim(),openingFloat:String(form.get('openingFloat')??''),reason:String(form.get('reopenReason')??'').trim(),requestId:crypto.randomUUID()};
  if(!/^[0-9a-f-]{36}$/i.test(command.reference)||!command.reason){setReopenError('Enter the closed shift reference and a reason.');return;}
  try{sessionStorage.setItem(reopenStorageKey,JSON.stringify(command));}catch{setReopenError('Cannot save the command. No request was sent.');return;}
  setAttempt(command);setReopening(true);setReopenError('');setReopened('');
  try{
   const result=await api(`/sessions/${encodeURIComponent(command.reference)}/reopen`,{openingFloat:command.openingFloat,reason:command.reason,requestId:command.requestId});
   if(!result?.id||result.previousSessionId!==command.reference)throw new Error('Reopen outcome unavailable');
   sessionStorage.removeItem(reopenStorageKey);setAttempt(undefined);setReopened(result.id);
  }catch(error){
   if(!attempt&&error instanceof ApiError&&[400,403,404,409].includes(error.status)){
    sessionStorage.removeItem(reopenStorageKey);setAttempt(undefined);setReopenError(error.message);
   }else setReopenError('Reopen outcome is uncertain. Retry the saved request.');
  }finally{setReopening(false);}
 }
 const [drawerReference,setDrawerReference]=useState('');
 const [drawerReview,setDrawerReview]=useState<DrawerReview>();
 const [drawerBusy,setDrawerBusy]=useState(false),[drawerError,setDrawerError]=useState('');
 async function loadDrawerReview(event:React.FormEvent<HTMLFormElement>){
  event.preventDefault();
  if(!canReviewDrawer||disabled||drawerBusy)return;
  setDrawerReview(undefined);setDrawerError('');setDrawerBusy(true);
  try{
   const review:DrawerReview=await api(`/sessions/${encodeURIComponent(drawerReference.trim())}/drawer-review`);
   if(review.drawer.sessionId!==drawerReference.trim())throw new Error('Unexpected shift reference');
   setDrawerReview(review);
  }catch{setDrawerError('Drawer unavailable. Check the shift reference and register assignment.');}
  finally{setDrawerBusy(false);}
 }
 const [filters,setFilters]=useState(initial),[applied,setApplied]=useState(initial),[history,setHistory]=useState<History>(),[busy,setBusy]=useState(false),[error,setError]=useState('');const generation=useRef(0);
 useEffect(()=>{generation.current++;setHistory(undefined);setError('');setBusy(false);return()=>{generation.current++;};},[disabled,revision]);
 function edit(key:keyof Filters,value:string){generation.current++;setFilters(previous=>({...previous,[key]:value}));setHistory(undefined);setError('');}
 async function load(index:number,query:Filters){
  if(busy||disabled)return;if(query.from&&query.to&&query.from>query.to){setError('From date must not follow to date.');return;}
  const current=++generation.current;setBusy(true);setHistory(undefined);setError('');const params=new URLSearchParams({reference:query.reference.trim(),page:String(index),size:'12'});if(query.from)params.set('from',query.from);if(query.to)params.set('to',query.to);
  try{const value:History=await api(`/sessions/history?${params}`);if(current===generation.current){setHistory(value);setApplied({...query,from:value.from,to:value.to});}}
  catch{if(current===generation.current)setError('Closed shifts unavailable. Check your login, POS_VIEW permission and a UTC range of at most 366 days.');}
  finally{if(current===generation.current)setBusy(false);}
 }
 return <section id="shift-history" className="shift-history" aria-label="My closed shifts" aria-busy={busy}><div className="section-heading"><div><span className="eyebrow">Drawer records</span><h2>My closed shifts</h2></div><span className="badge">Your assigned branch</span></div><p>Your completed drawer counts only. Recorded closing values are snapshots, not current drawer balances or a sales report. Loading history does not resume a shift or reconcile a saved command.</p>
 <form className="history-filters" onSubmit={e=>{e.preventDefault();void load(0,filters);}}>
 <label>Closed shift reference<input maxLength={36} value={filters.reference} disabled={busy||disabled} onChange={e=>edit('reference',e.target.value)}/></label>
 <label>Closed from date (UTC)<input type="date" value={filters.from} disabled={busy||disabled} onChange={e=>edit('from',e.target.value)}/></label>
 <label>Closed to date (UTC)<input type="date" value={filters.to} disabled={busy||disabled} onChange={e=>edit('to',e.target.value)}/></label>
 <button disabled={busy||disabled}>{busy?'Loading closed shifts...':'Load my closed shifts'}</button></form><p className="bill-hint">Default: last 30 UTC days by close time. Choose earlier dates for older shifts. Open and awaiting-review shifts are excluded.</p>{error&&<p role="alert">{error}</p>}
 {canReviewDrawer&&<form className="history-filters" aria-label="Supervisor drawer review" onSubmit={loadDrawerReview}>
  <h3>Review a cashier drawer</h3>
  <label>Shift reference for drawer review<input required value={drawerReference} maxLength={36} disabled={disabled||drawerBusy}
   onChange={event=>{setDrawerReference(event.target.value);setDrawerReview(undefined);setDrawerError('');}}/></label>
  <button disabled={disabled||drawerBusy||!drawerReference.trim()}>Load cashier drawer</button>
  {drawerError&&<p role="alert">{drawerError}</p>}
  {drawerReview&&<div role="status"><p>Register {drawerReview.registerId} · Cashier {drawerReview.cashier} · {drawerReview.drawer.state}</p>
   <dl><dt>Opening float</dt><dd>{money(drawerReview.drawer.openingFloat)}</dd>
    <dt>Expected drawer cash</dt><dd>{money(drawerReview.drawer.expectedCash)}</dd>
    <dt>Counted drawer cash</dt><dd>{money(drawerReview.drawer.countedCash)}</dd>
    <dt>Cash variance</dt><dd>{money(drawerReview.drawer.variance)}</dd></dl></div>}
 </form>}
 {reopenStorageKey&&<form className="history-filters" aria-label="Supervisor shift reopening" onSubmit={reopen}>
  <h3>Reopen a register</h3>
  <p>Open a new shift on the same register under your account. The previous drawer count stays in history.</p>
  {reopenError&&<p role="alert">{reopenError}</p>}{reopened&&<p role="status">New shift reference {reopened}. Resume it from Cashier Session.</p>}
  <fieldset key={attempt?.requestId??reopened} disabled={disabled||reopening||!!attempt}>
   <label>Previous closed shift reference<input name="closedShift" required maxLength={36} defaultValue={attempt?.reference}/></label>
   <label>New opening float<input name="openingFloat" type="number" min="0" max="999999999999.99" step="0.01" required defaultValue={attempt?.openingFloat}/></label>
   <label>Supervisor reopening reason<input name="reopenReason" required maxLength={250} defaultValue={attempt?.reason}/></label>
  </fieldset>
  <button disabled={disabled||reopening}>{attempt?'Retry same reopen request':'Reopen register as a new shift'}</button>
 </form>}
 {history&&<><p role="status">{history.totalElements} closed shifts · Branch {history.branchId} · {history.from} through {history.to} UTC</p>{!history.items.length&&<p>No closed shifts on this page. Try another date range or reload page one.</p>}<ul className="closed-shift-list">{history.items.map(shift=><li key={shift.id}><div className="section-heading"><h3>Register {shift.registerId}</h3><span className="badge">CLOSED</span></div><p className="order-reference">{shift.id}</p><time dateTime={shift.closedAt}>{new Date(shift.closedAt).toLocaleString()} local close time</time><dl><dt>Opening float</dt><dd>{money(shift.openingFloat)}</dd><dt>Recorded expected cash</dt><dd>{money(shift.expectedCash)}</dd><dt>Counted closing cash</dt><dd>{money(shift.countedCash)}</dd><dt>Closing variance</dt><dd className={shift.variance!==null&&Number(shift.variance)!==0?'shift-variance':''}>{money(shift.variance)}</dd></dl><p>{shift.variance===null?'Historical variance was not recorded.':Number(shift.variance)===0?'Count matched the recorded expectation.':'Closed with a recorded difference. This is not an instruction to adjust cash.'}</p></li>)}</ul><nav className="catalogue-pagination" aria-label="Closed shift pages"><button className="secondary" disabled={busy||disabled||history.page===0} onClick={()=>void load(history.page-1,applied)}>Previous closed shifts</button><span>Page {history.page+1} of {Math.max(1,history.totalPages)}</span><button disabled={busy||disabled||history.page>=history.totalPages-1||history.page>=10000} onClick={()=>void load(history.page+1,applied)}>Next closed shifts</button></nav><p>Newest close time first, with session ID breaking ties. Reload after closing another shift; pages can shift as new closures are recorded.</p></>}
 </section>;
}
