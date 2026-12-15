import { useEffect, useState, type FormEvent } from 'react';
import { vendorApi } from './api';
import { useSession } from './session';

type CustomerRelationship={relationshipId:string;customerId:number;displayName:string;consentAt:string;provenance:string};
type CrmNote={id:number;relationshipId:string;note:string;createdBy:string;updatedBy:string;createdAt:string;updatedAt:string;version:number};
type Payment={attemptId:string;method:string;state:string;amount:number;currency:string;paymentMode:string;providerKey:string|null;providerReference:string|null;createdAt:string;confirmedAt:string|null};
type Purchase={orderId:string;channel:string;orderStatus:string;total:number;currency:string;createdAt:string|null;invoiceNumber:string|null;payments:Payment[]};

export default function VendorCustomerCrm(){
 const {account}=useSession(); const permissions=account?.permissions??[];
 const canView=permissions.includes('CRM_NOTE_VIEW'),canCreate=permissions.includes('CRM_NOTE_CREATE'),canUpdate=permissions.includes('CRM_NOTE_UPDATE');
 const [customers,setCustomers]=useState<CustomerRelationship[]>([]),[selected,setSelected]=useState('');
 const [notes,setNotes]=useState<CrmNote[]>([]),[draft,setDraft]=useState(''),[reason,setReason]=useState('');
 const [purchases,setPurchases]=useState<Purchase[]>([]),[purchaseError,setPurchaseError]=useState('');
 const canViewPurchases=permissions.includes('CUSTOMER_RELATION_VIEW')&&permissions.includes('POS_REPORT_VIEW');
 const [editing,setEditing]=useState<CrmNote>(),[showNoteForm,setShowNoteForm]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');

 useEffect(()=>{if(!permissions.includes('CUSTOMER_RELATION_VIEW')){setCustomers([]);return;}let active=true;setBusy(true);setError('');
  vendorApi('/customers').then((items:CustomerRelationship[])=>{if(active){setCustomers(items);setSelected(current=>current||(items.length?items[0].relationshipId:''));}})
   .catch(e=>{if(active)setError((e as Error).message||'Customer relationships could not be loaded.');})
   .finally(()=>{if(active)setBusy(false);});
  return()=>{active=false;};
 },[account?.tenantId,account?.username,permissions.includes('CUSTOMER_RELATION_VIEW')]);

 useEffect(()=>{if(!selected||!canView){setNotes([]);return;}let active=true;setBusy(true);setError('');
  vendorApi('/customers/'+encodeURIComponent(selected)+'/crm-notes').then((items:CrmNote[])=>{if(active)setNotes(items);})
   .catch(e=>{if(active)setError((e as Error).message||'Private CRM notes could not be loaded.');})
   .finally(()=>{if(active)setBusy(false);});
  return()=>{active=false;};
 },[selected,canView,account?.tenantId,account?.username]);

 useEffect(()=>{if(!selected||!canViewPurchases){setPurchases([]);setPurchaseError('');return;}let active=true;setPurchaseError('');
  vendorApi('/customers/'+encodeURIComponent(selected)+'/purchase-history').then((items:Purchase[])=>{if(active)setPurchases(items);})
   .catch(e=>{if(active)setPurchaseError((e as Error).message||'Purchase history could not be loaded.');});
  return()=>{active=false;};
 },[selected,canViewPurchases,account?.tenantId,account?.username]);

 async function saveNote(event:FormEvent){event.preventDefault();if(!selected||!draft.trim()||!reason.trim())return;
  setBusy(true);setError('');setNotice('');
  try{const path='/customers/'+encodeURIComponent(selected)+'/crm-notes';
   if(editing){await vendorApi(path+'/'+editing.id,'PUT',{expectedVersion:editing.version,note:draft,reason});setNotice('Private note updated.');}
   else{await vendorApi(path,'POST',{note:draft,reason});setNotice('Private note added.');}
   setNotes(await vendorApi(path));setDraft('');setReason('');setEditing(undefined);setShowNoteForm(false);
  }catch(e){setError((e as Error).message||'The CRM note could not be saved.');}finally{setBusy(false);}
 }
 return <section className="customer-crm" aria-labelledby="customer-crm-title">
  <h1 id="customer-crm-title">Customer relationships &amp; private CRM</h1>
  <p>Relationships and notes belong only to the active vendor tenant. Customers and other vendors cannot view this private workspace data.</p>
  {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
  {permissions.includes("CUSTOMER_RELATION_VIEW")&&<section aria-label="Vendor customer relationships"><h2>Linked customers</h2>
   {busy&&!customers.length&&<p role="status">Loading customer relationships…</p>}
   {!busy&&!customers.length&&<p className="empty-state">No verified customer relationships are available for this vendor.</p>}
   {!!customers.length&&<label>Select customer<select value={selected} onChange={e=>{setSelected(e.target.value);setEditing(undefined);setDraft('');setReason('');}}>
    {customers.map(c=><option key={c.relationshipId} value={c.relationshipId}>{c.displayName}</option>)}
   </select></label>}
  </section>}
  {selected&&<section aria-label="Customer purchase history"><h2>Purchases with this vendor</h2>
   {!canViewPurchases&&<p>Purchase history requires both customer-relationship view and vendor report permissions.</p>}
   {canViewPurchases&&purchaseError&&<p role="alert">{purchaseError}</p>}
   {canViewPurchases&&!purchaseError&&!purchases.length&&<p className="empty-state">No purchases are linked to this consented vendor relationship.</p>}
   {canViewPurchases&&purchases.length>0&&<div className="table-scroll"><table className="data-table"><thead><tr><th>Order</th><th>Channel</th><th>Status</th><th>Total</th><th>Invoice</th><th>Payment attempts</th></tr></thead><tbody>{purchases.map(purchase=><tr key={purchase.orderId}>
    <td>{purchase.orderId}<small>{purchase.createdAt?new Date(purchase.createdAt).toLocaleString():'Date not recorded'}</small></td>
    <td>{purchase.channel==='ONLINE'?'Online':'Store POS'}</td><td>{purchase.orderStatus}</td>
    <td>{purchase.currency} {Number(purchase.total).toFixed(2)}</td><td>{purchase.invoiceNumber??'—'}</td>
    <td>{purchase.payments.length?purchase.payments.map(payment=><div key={payment.attemptId}>
      <strong>{payment.method} · {payment.state.replaceAll('_',' ')}</strong>
      <small>{payment.paymentMode==='MOCK'?'System simulation — no funds collected':payment.paymentMode}</small>
      <small>{payment.currency} {Number(payment.amount).toFixed(2)} · {payment.providerReference??'No provider reference'}</small>
    </div>):'No payment attempt recorded'}</td>
   </tr>)}</tbody></table></div>}
   <p>Only orders for this linked customer under the active vendor tenant are shown. Other vendors’ transactions are not available here. Mock amounts are simulated records, not bank settlement.</p>
  </section>}
  {selected&&<section aria-label="Private customer notes"><h2>Private CRM notes</h2>
   {!canView&&<p>Your role does not include CRM_NOTE_VIEW.</p>}
   {canView&&!notes.length&&<p className="empty-state">No private notes have been recorded for this relationship.</p>}
   {canView&&<ul>{notes.map(n=><li key={n.id}><p>{n.note}</p><small>Updated by {n.updatedBy} · {new Date(n.updatedAt).toLocaleString()}</small>
    {canUpdate&&<button type="button" className="secondary" disabled={busy} onClick={()=>{setEditing(n);setDraft(n.note);setReason('');setShowNoteForm(true);}}>Edit note</button>}
   </li>)}</ul>}
   {canCreate&&!editing&&!showNoteForm&&<button type="button" disabled={busy} onClick={()=>{setDraft('');setReason('');setShowNoteForm(true);}}>Add private note</button>}
   {(canCreate||(Boolean(editing)&&canUpdate))&&showNoteForm&&<form onSubmit={saveNote}><h3>{editing?'Update private note':'Add private note'}</h3>
    <label>Note<textarea required maxLength={2000} rows={4} value={draft} onChange={e=>setDraft(e.target.value)}/></label>
    <label>Reason for change<input required maxLength={500} value={reason} onChange={e=>setReason(e.target.value)}/></label>
    <button type="submit" disabled={busy||!draft.trim()||!reason.trim()}>{editing?'Save note changes':'Add private note'}</button>
    <button type="button" className="secondary" disabled={busy} onClick={()=>{setEditing(undefined);setDraft('');setReason('');setShowNoteForm(false);}}>Cancel</button>
   </form>}
  </section>}
 </section>;
}
