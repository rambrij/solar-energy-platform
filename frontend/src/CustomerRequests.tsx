import {useCallback,useEffect,useState} from 'react';
import {requestReference} from './navigation';
import {useLocationSearch} from './RouteOutlet';
import {marketplaceApi} from './marketplaceApi';

type Request={
 id:number;vendorName:string;productName:string|null;message:string;status:string;createdAt:string;
 history?:{status:string;occurredAt:string}[];
 surveys:{id:number;scheduledAt:string;status:string;confirmedAt?:string|null;summary?:string|null;version?:number}[];
};

export default function CustomerRequests(){
 const reference=requestReference(useLocationSearch());
 const [requests,setRequests]=useState<Request[]>();
 const [busy,setBusy]=useState(false);
 const [error,setError]=useState('');
 const [confirming,setConfirming]=useState<number>();
 const load=useCallback(async()=>{
  setBusy(true);setError('');
  try{setRequests(await (reference?marketplaceApi(`/api/v1/customer/requests?request=${reference}`):marketplaceApi('/api/v1/customer/requests')));}
  catch{setRequests(undefined);setError('Your requests could not be loaded. Try again.');}
  finally{setBusy(false);}
 },[reference]);
 useEffect(()=>{if(reference)void load();},[reference,load]);
 async function confirm(survey:Request['surveys'][number]){
  setConfirming(survey.id);setError('');
  try{
   await marketplaceApi(`/api/v1/customer/site-surveys/${survey.id}/confirmation`,'POST',{expectedVersion:survey.version});
   await load();
  }catch(e){setError((e as Error).message||'Confirmation failed. Refresh your requests.');}
  finally{setConfirming(undefined);}
 }
 return <section className="customer-dashboard-card" aria-labelledby="customer-requests-title">
  <div className="customer-dashboard-card-heading">
   <h3 id="customer-requests-title">Your requests</h3>
   <a href="/customer/quotations">My Quotations</a>
  </div>
  <p>Track enquiries and survey appointments linked to this account.</p>
  <button type="button" className="secondary" disabled={busy} onClick={()=>void load()}>{requests?'Refresh requests':'Load your requests'}</button>
  {busy&&<p role="status">Loading requests…</p>}
  {error&&<p role="alert">{error}</p>}
  {!busy&&requests?.length===0&&<p>{reference?'This request is unavailable to your account.':'No requests have been linked to this account.'}</p>}
  {reference&&<a href="/customer/dashboard">View all customer requests</a>}
  {requests&&<ul className="customer-dashboard-orders">{requests.map(request=><li key={request.id}>
   <h4>Request #{request.id} · {request.vendorName}</h4>
   <p>{request.productName&&request.productName+' · '}{request.status} · <time dateTime={request.createdAt}>{new Date(request.createdAt).toLocaleString()}</time></p>
   {request.history&&request.history.length>0&&<ol aria-label="Request status history">
    {request.history.map((entry,index)=><li key={index}>{entry.status} · <time dateTime={entry.occurredAt}>{new Date(entry.occurredAt).toLocaleString()}</time></li>)}
   </ol>}
   <p style={{whiteSpace:'pre-wrap'}}>{request.message}</p>
   {request.surveys.length>0&&<ul aria-label="Site surveys">{request.surveys.map(survey=><li key={survey.id}>
    Site survey · {survey.status} · <time dateTime={survey.scheduledAt}>{new Date(survey.scheduledAt).toLocaleString()}</time>
    {survey.confirmedAt&&<p>Appointment confirmed</p>}
    {survey.status==='SCHEDULED'&&!survey.confirmedAt&&survey.version!==undefined&&new Date(survey.scheduledAt).getTime()>Date.now()&&
     <button type="button" className="secondary" disabled={confirming!==undefined||busy} onClick={()=>void confirm(survey)}>Confirm appointment</button>}
    {survey.summary&&<p>{survey.summary}</p>}
   </li>)}</ul>}
  </li>)}</ul>}
 </section>;
}
