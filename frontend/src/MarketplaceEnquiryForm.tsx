import {useEffect,useState,type FormEvent} from 'react';
import {marketplaceApi} from './marketplaceApi';
import {useSession} from './session';

const requestGuidance = {
 'Get a Quotation': 'The vendor will review your requirements and may ask for more details before sending an offer.',
 'Request a Site Survey': 'The vendor will contact you to arrange a survey. Sending this request does not book an appointment.',
 'General Enquiry': 'The vendor can reply using the contact details you share.',
};
type RequestSubject = keyof typeof requestGuidance;

export default function MarketplaceEnquiryForm({slug,productId,productName,packageSku}:{slug:string;productId?:number;productName?:string;packageSku?:string}){
 const {account}=useSession();
 const customer=account?.actorType==='CUSTOMER';
 const accountEmail=customer&&account.username?.includes('@')?account.username.trim():'';
 const general=productId===undefined;
 const [open,setOpen]=useState(general),[name,setName]=useState(''),[contactEmail,setContactEmail]=useState<string>();
 const [phone,setPhone]=useState(''),[message,setMessage]=useState(''),[subject,setSubject]=useState<RequestSubject>('Get a Quotation');
 const [consent,setConsent]=useState(false),[link,setLink]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 const email=link?accountEmail:(contactEmail??accountEmail);
 useEffect(()=>{
  if(!general||!customer||!open)return;
  let active=true;
  marketplaceApi('/api/v1/customer/profile').then(profile=>{
   if(active&&typeof profile?.displayName==='string')setName(value=>value||profile.displayName);
  }).catch(()=>{/* The form can still be filled in manually. */});
  return ()=>{active=false;};
 },[customer,general,open]);
 async function submit(event:FormEvent){
  event.preventDefault();if(!consent||!email.trim())return;
  setBusy(true);setError('');setNotice('');
  try{
   const enquiryMessage=packageSku?'Package SKU: '+packageSku+'\n\n'+(general?subject+'\n\n':'')+message:(general?subject+'\n\n'+message:message);
   const receipt=await marketplaceApi(`/api/v1/marketplace/vendors/${encodeURIComponent(slug)}/enquiries`,'POST',{contactName:name,contactEmail:email,contactPhone:phone,message:enquiryMessage,productId,consent,linkToAccount:link});
   setNotice('Your enquiry has been sent to this vendor.'+(receipt?.id?' Reference #'+receipt.id+'.':'')+(link?' Track it in My Dashboard under Your requests.':''));setOpen(false);
   setName('');setContactEmail(undefined);setPhone('');setMessage('');setConsent(false);setLink(false);
  }catch(e){setError((e as Error).message||'The enquiry could not be sent.');}finally{setBusy(false);}
 }
 return <section aria-label={general?'Contact this vendor':'Ask this vendor about the product'}><h3>{packageSku?'Ask about package '+packageSku:general?'Contact this vendor':`Ask this vendor about ${productName}`}</h3>
  {packageSku&&<p>Package reference: <strong>{packageSku}</strong>. This reference will be included with your enquiry.</p>}
  <p>Share your question directly with this vendor. Your details are shared only after you give consent.</p>
  {notice&&<p role="status">{notice}</p>}{error&&<p role="alert">{error}</p>}
  {!open?<button type="button" className="secondary" onClick={()=>setOpen(true)}>{general?'Send another enquiry':'Send a product enquiry'}</button>:
  <form onSubmit={submit}>
   {general&&<><label>What do you need?<select value={subject} onChange={e=>setSubject(e.target.value as RequestSubject)}><option>Get a Quotation</option><option>Request a Site Survey</option><option>General Enquiry</option></select></label><p>{requestGuidance[subject]}</p></>}
   <label>Your name<input required maxLength={120} value={name} onChange={e=>setName(e.target.value)}/></label>
   <label>Email address<input required type="email" maxLength={254} value={email} readOnly={link} onChange={e=>setContactEmail(e.target.value)}/></label>
   <label>Phone (optional)<input maxLength={30} value={phone} onChange={e=>setPhone(e.target.value)}/></label>
   <label>Your question<textarea required maxLength={packageSku?1850:general?1960:2000} rows={4} value={message} onChange={e=>setMessage(e.target.value)}/></label>
   <label><input type="checkbox" checked={consent} onChange={e=>setConsent(e.target.checked)}/> I agree to share my contact details and message with this vendor so they can respond.</label>
   {(accountEmail||link)&&<label><input type="checkbox" checked={link} onChange={e=>{setLink(e.target.checked);setError('');}}/> Link this enquiry to my customer account. Linked enquiries use your sign-in email.</label>}
   <button type="submit" disabled={busy||!consent||!name.trim()||!email.trim()||!message.trim()}>{busy?'Sending enquiry…':'Send enquiry'}</button>
   {!general&&<button type="button" className="secondary" disabled={busy} onClick={()=>setOpen(false)}>Cancel enquiry</button>}
  </form>}
 </section>;
}
