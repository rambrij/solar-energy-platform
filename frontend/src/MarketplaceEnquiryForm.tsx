import {useEffect,useState,type FormEvent} from 'react';
import {marketplaceApi} from './marketplaceApi';
import {useSession} from './session';

const requestGuidance = {
 'Get a Quotation': 'The vendor will review your requirements and may ask for more details before sending an offer.',
 'Request a Site Survey': 'The vendor will contact you to arrange a survey. Sending this request does not book an appointment.',
 'General Enquiry': 'The vendor can reply using the contact details you share.',
};
type RequestSubject = keyof typeof requestGuidance;
type RequestItem = {kind:'product'|'package'; id:number; name:string; sku?:string; overview?:string};
const requestTypes: Record<RequestSubject,string> = {
 'Get a Quotation':'QUOTATION',
 'Request a Site Survey':'SITE_SURVEY',
 'General Enquiry':'GENERAL_ENQUIRY',
};

export default function MarketplaceEnquiryForm({slug,vendorName,item,collapsed=false}:{slug:string;vendorName?:string;item?:RequestItem;collapsed?:boolean}){
 const {account}=useSession();
 const customer=account?.actorType==='CUSTOMER';
 const accountEmail=customer&&account.username?.includes('@')?account.username.trim():'';
 const [open,setOpen]=useState(!collapsed),[name,setName]=useState(''),[contactEmail,setContactEmail]=useState<string>();
 const [phone,setPhone]=useState(''),[message,setMessage]=useState(''),[subject,setSubject]=useState<RequestSubject>(item?.kind==='product'?'General Enquiry':'Get a Quotation');
 const [consent,setConsent]=useState(false),[link,setLink]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 const email=link?accountEmail:(contactEmail??accountEmail);
 useEffect(()=>{
  if(!accountEmail||!open)return;
  let active=true;
  marketplaceApi('/api/v1/customer/profile').then(profile=>{
   if(active&&typeof profile?.displayName==='string')setName(value=>value||profile.displayName);
  }).catch(()=>{/* The form can still be filled in manually. */});
  return ()=>{active=false;};
 },[accountEmail,open]);
 async function submit(event:FormEvent){
  event.preventDefault();if(!consent||!email.trim())return;
  setBusy(true);setError('');setNotice('');
  try{
   const receipt=await marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/enquiries`,'POST',{contactName:name,contactEmail:email,contactPhone:phone,message,requestType:requestTypes[subject],productId:item?.kind==='product'?item.id:undefined,packageId:item?.kind==='package'?item.id:undefined,consent,linkToAccount:link});
   setNotice('Your enquiry has been sent to this vendor.'+(receipt?.id?' Reference #'+receipt.id+'.':'')+(link?' Track it in My Dashboard under Your requests.':''));setOpen(false);
   setName('');setContactEmail(undefined);setPhone('');setMessage('');setConsent(false);setLink(false);
  }catch(e){setError((e as Error).message||'The enquiry could not be sent.');}finally{setBusy(false);}
 }
 return <section aria-label="Vendor enquiry form"><h3>{item?`Ask about ${item.name}`:'Contact this vendor'}</h3>
  {vendorName&&<p>Vendor: {vendorName}</p>}
  {item?.sku&&<p>{item.kind==='package'?'Package reference':'Product reference'}: <strong>{item.sku}</strong></p>}
  {item?.overview&&<p>{item.overview}</p>}
  <p>Share your question directly with this vendor. Your details are shared only after you give consent.</p>
  {notice&&<p role="status">{notice}</p>}{error&&<p role="alert">{error}</p>}
  {!open?<button type="button" className="secondary" onClick={()=>setOpen(true)}>{notice?'Send another enquiry':'Send a product enquiry'}</button>:
  <form onSubmit={submit}>
   <label>What do you need?<select value={subject} onChange={e=>setSubject(e.target.value as RequestSubject)}><option>Get a Quotation</option><option>Request a Site Survey</option><option>General Enquiry</option></select></label><p>{requestGuidance[subject]}</p>
   <label>Your name<input required maxLength={120} value={name} onChange={e=>setName(e.target.value)}/></label>
   <label>Email address<input required type="email" maxLength={254} value={email} readOnly={link} onChange={e=>setContactEmail(e.target.value)}/></label>
   <label>Phone (optional)<input maxLength={30} value={phone} onChange={e=>setPhone(e.target.value)}/></label>
   <label>Your question<textarea required maxLength={1500} rows={4} value={message} onChange={e=>setMessage(e.target.value)}/></label>
   <label><input type="checkbox" checked={consent} onChange={e=>setConsent(e.target.checked)}/> I agree to share my contact details and message with this vendor so they can respond.</label>
   {(accountEmail||link)&&<label><input type="checkbox" checked={link} onChange={e=>{setLink(e.target.checked);setError('');}}/> Link this enquiry to my customer account. Linked enquiries use your sign-in email.</label>}
   <button type="submit" disabled={busy||!consent||!name.trim()||!email.trim()||!message.trim()}>{busy?'Sending enquiry…':'Send enquiry'}</button>
   {collapsed&&<button type="button" className="secondary" disabled={busy} onClick={()=>setOpen(false)}>Cancel enquiry</button>}
  </form>}
 </section>;
}
