import {useEffect,useState,type FormEvent} from 'react';
import {ApiError,vendorApi} from './api';
import {useSession} from './session';

type Supplier={id:string;name:string;contactName:string|null;email:string|null;phone:string|null;addressLine1:string|null;addressLine2:string|null;city:string|null;region:string|null;postalCode:string|null;countryCode:string|null;taxIdentifierType:string|null;taxIdentifierValue:string|null;paymentTerms:string|null;internalNotes:string|null;status:'ACTIVE'|'INACTIVE';version:number;createdAt:string;updatedAt:string};
type ProductMapping={productId:number;sku:string;productName:string;supplierSku:string|null;preferred:boolean;active:boolean};
type Audit={eventType:string;actor:string;reason:string;beforeState:string|null;afterState:string;occurredAt:string};
type Detail={supplier:Supplier;products:ProductMapping[];auditHistory:Audit[]};
type Page={items:Supplier[];page:number;size:number;totalElements:number;totalPages:number};
type Product={id:number;sku:string;name:string};
const emptyForm={name:'',contactName:'',email:'',phone:'',addressLine1:'',addressLine2:'',city:'',region:'',postalCode:'',countryCode:'',taxIdentifierType:'',taxIdentifierValue:'',paymentTerms:'',internalNotes:'',reason:''};
export default function SupplierManagement(){
 const {account}=useSession();
 const canView=!!account?.permissions.includes('SUPPLIER_VIEW');
 const canManage=!!account?.permissions.includes('SUPPLIER_MANAGE');
 const canMap=canView&&canManage&&!!account?.permissions.includes('PRODUCT_VIEW');
 const [page,setPage]=useState<Page>(),[pageIndex,setPageIndex]=useState(0);
 const [query,setQuery]=useState(''),[appliedQuery,setAppliedQuery]=useState('');
 const [status,setStatus]=useState('ACTIVE'),[appliedStatus,setAppliedStatus]=useState('ACTIVE');
 const [detail,setDetail]=useState<Detail>(),[products,setProducts]=useState<Product[]>([]);
 const [showForm,setShowForm]=useState(false),[editing,setEditing]=useState<Supplier>();
 const [form,setForm]=useState(emptyForm),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 const [showMapping,setShowMapping]=useState(false),[mappingProduct,setMappingProduct]=useState(''),[supplierSku,setSupplierSku]=useState(''),[preferred,setPreferred]=useState(false),[mappingActive,setMappingActive]=useState(true);
 async function load(nextPage=0,nextQuery=appliedQuery,nextStatus=appliedStatus){
  if(!canView)return;
  setBusy(true);setError('');
  try{
   const endpoint='/suppliers?q='+encodeURIComponent(nextQuery)+'&status='+encodeURIComponent(nextStatus)+'&page='+nextPage+'&size=20'; const response=await vendorApi(endpoint);
   setPage(response);setPageIndex(nextPage);setAppliedQuery(nextQuery);setAppliedStatus(nextStatus);
  }catch(e){setError(e instanceof ApiError?e.message:'Supplier directory is unavailable. Check permissions and retry.');}
  finally{setBusy(false);}
 }
 useEffect(()=>{if(canView)void load(0,'','ACTIVE');},[canView]);
 async function openSupplier(id:string){
  setBusy(true);setError('');
  try{const result=await vendorApi('/suppliers/'+encodeURIComponent(id));setDetail(result);}
  catch(e){setError(e instanceof ApiError?e.message:'Supplier details are unavailable.');}
  finally{setBusy(false);}
 }
 function beginCreate(){setEditing(undefined);setForm({...emptyForm});setDetail(undefined);setShowForm(true);}
 function beginEdit(value:Supplier){setEditing(value);setForm({
  ...emptyForm,name:value.name,contactName:value.contactName??'',email:value.email??'',phone:value.phone??'',
  addressLine1:value.addressLine1??'',addressLine2:value.addressLine2??'',city:value.city??'',region:value.region??'',
  postalCode:value.postalCode??'',countryCode:value.countryCode??'',taxIdentifierType:value.taxIdentifierType??'',
  taxIdentifierValue:value.taxIdentifierValue??'',paymentTerms:value.paymentTerms??'',internalNotes:value.internalNotes??'',reason:''
 });setDetail(undefined);setShowForm(true);}
 async function saveSupplier(event:FormEvent){
  event.preventDefault();if(!canManage)return;
  setBusy(true);setError('');setNotice('');
  const payload={...form,expectedVersion:editing?.version??null,reason:form.reason.trim()};
  try{
   const saved=await vendorApi(editing?'/suppliers/'+encodeURIComponent(editing.id):'/suppliers',editing?'PUT':'POST',payload);
   setShowForm(false);setEditing(undefined);setForm({...emptyForm});setNotice(editing?'Supplier updated.':'Supplier created.'); 
   if(canView){await load(0,appliedQuery,appliedStatus);if(saved?.id)await openSupplier(saved.id);}
  }catch(e){setError(e instanceof ApiError?e.message:'Supplier could not be saved. Reload the record before retrying.');}
  finally{setBusy(false);}
 }
 async function setActive(value:Supplier,active:boolean){
  setBusy(true);setError('');setNotice('');
  try{await vendorApi('/suppliers/'+encodeURIComponent(value.id)+'/status','PATCH',{expectedVersion:value.version,active,reason:active?'Supplier reactivated':'Supplier deactivated'});setNotice(active?'Supplier activated.':'Supplier deactivated.');setDetail(undefined);await load(pageIndex,appliedQuery,appliedStatus);}
  catch(e){setError(e instanceof ApiError?e.message:'Supplier status could not be updated.');}
  finally{setBusy(false);}
 }
 async function openMapping(value:Supplier){
  setDetail(undefined);setShowMapping(true);setError('');
  try{
   const [catalogue,mapped]=await Promise.all([
    vendorApi('/products?page=0&size=100'),
    vendorApi('/suppliers/'+encodeURIComponent(value.id)+'/products')
   ]);
   setProducts(catalogue.items??[]);setDetail({supplier:value,products:mapped,auditHistory:[]});
  }catch(e){setError(e instanceof ApiError?e.message:'Supplier product mappings are unavailable.');}
 }
 async function mapProduct(event:FormEvent){
  event.preventDefault();if(!detail||!canMap)return;
  setBusy(true);setError('');setNotice('');
  try{
   await vendorApi('/suppliers/'+encodeURIComponent(detail.supplier.id)+'/products','POST',{
    productId:Number(mappingProduct),supplierSku:supplierSku.trim()||null,preferred,active:mappingActive,reason:'Supplier product mapping maintained by vendor'
   });
   setNotice('Supplier SKU mapping saved.');setSupplierSku('');setMappingProduct('');setPreferred(false);setMappingActive(true);
   const mapped=await vendorApi('/suppliers/'+encodeURIComponent(detail.supplier.id)+'/products');
   setDetail({...detail,products:mapped});
  }catch(e){setError(e instanceof ApiError?e.message:'Supplier SKU mapping could not be saved.');}
  finally{setBusy(false);}
 }
 function editMapping(mapping:ProductMapping){
  setMappingProduct(String(mapping.productId));setSupplierSku(mapping.supplierSku??'');
  setPreferred(mapping.preferred);setMappingActive(mapping.active);
 }
 if(!canView&&!canManage)return <section aria-label="Supplier management"><h2>Suppliers</h2><p>SUPPLIER_VIEW or SUPPLIER_MANAGE permission is required.</p></section>;
 return <section aria-label="Supplier management" aria-busy={busy}>
  <header><h2>Suppliers</h2><p>Maintain tenant-owned supplier contacts, approved tax identifiers, payment terms and product SKU mappings.</p></header>
  {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
  {canManage&&!showForm&&<button type="button" disabled={busy} onClick={beginCreate}>Add Supplier</button>}
  {canManage&&showForm&&<form onSubmit={saveSupplier} aria-label={editing?'Edit supplier':'Add supplier'}>
   <h3>{editing?'Edit supplier':'Add supplier'}</h3>
   <label>Supplier name<input autoFocus required maxLength={180} value={form.name} onChange={e=>setForm({...form,name:e.target.value})}/></label>
   <label>Contact person<input maxLength={120} value={form.contactName} onChange={e=>setForm({...form,contactName:e.target.value})}/></label>
   <label>Email<input type="email" maxLength={254} value={form.email} onChange={e=>setForm({...form,email:e.target.value})}/></label>
   <label>Phone<input maxLength={40} value={form.phone} onChange={e=>setForm({...form,phone:e.target.value})}/></label>
   <label>Address line 1<input maxLength={180} value={form.addressLine1} onChange={e=>setForm({...form,addressLine1:e.target.value})}/></label>
   <label>Address line 2<input maxLength={180} value={form.addressLine2} onChange={e=>setForm({...form,addressLine2:e.target.value})}/></label>
   <label>City<input maxLength={100} value={form.city} onChange={e=>setForm({...form,city:e.target.value})}/></label>
   <label>State or region<input maxLength={100} value={form.region} onChange={e=>setForm({...form,region:e.target.value})}/></label>
   <label>Postal code<input maxLength={30} value={form.postalCode} onChange={e=>setForm({...form,postalCode:e.target.value})}/></label>
   <label>Country code (ISO 3166-1 alpha-2)<input maxLength={2} value={form.countryCode} onChange={e=>setForm({...form,countryCode:e.target.value.toUpperCase()})}/></label>
   <label>Tax identifier type<select value={form.taxIdentifierType} onChange={e=>setForm({...form,taxIdentifierType:e.target.value})}><option value="">None</option><option value="GSTIN">GSTIN</option><option value="PAN">PAN</option><option value="VAT">VAT</option><option value="OTHER">Other approved identifier</option></select></label>
   <label>Tax identifier<input maxLength={64} value={form.taxIdentifierValue} onChange={e=>setForm({...form,taxIdentifierValue:e.target.value.toUpperCase()})}/></label>
   <label>Payment terms<input maxLength={100} value={form.paymentTerms} onChange={e=>setForm({...form,paymentTerms:e.target.value})}/></label>
   <label>Internal notes<textarea maxLength={2000} rows={3} value={form.internalNotes} onChange={e=>setForm({...form,internalNotes:e.target.value})}/></label>
   <label>Reason for change<input required maxLength={500} value={form.reason} onChange={e=>setForm({...form,reason:e.target.value})}/></label>
   <button disabled={busy||!form.name.trim()||!form.reason.trim()}>{editing?'Save supplier':'Create supplier'}</button>
   <button type="button" className="secondary" disabled={busy} onClick={()=>setShowForm(false)}>Cancel</button>
  </form>}
  {canView&&<>
   <form onSubmit={e=>{e.preventDefault();void load(0,query.trim(),status);}}>
    <label>Search suppliers<input type="search" maxLength={100} value={query} onChange={e=>setQuery(e.target.value)} placeholder="Name, contact, email or phone"/></label>
    <label>Supplier status<select value={status} onChange={e=>setStatus(e.target.value)}><option value="ACTIVE">Active</option><option value="INACTIVE">Inactive</option></select></label>
    <button disabled={busy}>Search suppliers</button>
   </form>
   {page?.items.length===0&&<p>No suppliers match the selected filters.</p>}
   {page&&<div className="table-scroll"><table><caption>Supplier directory</caption><thead><tr><th scope="col">Supplier</th><th scope="col">Contact</th><th scope="col">Status</th><th scope="col">Payment terms</th><th scope="col">Actions</th></tr></thead><tbody>
    {page.items.map(value=><tr key={value.id}><th scope="row">{value.name}</th><td>{value.contactName||value.email||value.phone||'—'}</td><td>{value.status}</td><td>{value.paymentTerms||'—'}</td><td><button type="button" disabled={busy} onClick={()=>void openSupplier(value.id)}>View details</button>{canManage&&<><button type="button" className="secondary" disabled={busy} onClick={()=>beginEdit(value)}>Edit</button><button type="button" className="secondary" disabled={busy} onClick={()=>void setActive(value,value.status!=='ACTIVE')}>{value.status==='ACTIVE'?'Deactivate':'Activate'}</button></>}{canMap&&<button type="button" className="secondary" disabled={busy} onClick={()=>void openMapping(value)}>Manage product SKUs</button>}</td></tr>)}
   </tbody></table></div>}
   {page&&page.totalPages>1&&<nav aria-label="Supplier pages" className="pagination-controls"><button type="button" disabled={busy||pageIndex===0} onClick={()=>void load(pageIndex-1)}>Previous</button><span>Page {pageIndex+1} of {page.totalPages}</span><button type="button" disabled={busy||pageIndex+1>=page.totalPages} onClick={()=>void load(pageIndex+1)}>Next</button></nav>}
  </>}
  {detail&&!showForm&&<section aria-label="Supplier details"><h3>{detail.supplier.name}</h3><p>{detail.supplier.email||'No email'} · {detail.supplier.phone||'No phone'} · {detail.supplier.status}</p><p>{[detail.supplier.addressLine1,detail.supplier.addressLine2,detail.supplier.city,detail.supplier.region,detail.supplier.postalCode,detail.supplier.countryCode].filter(Boolean).join(', ')||'No address recorded'}</p><p>Tax identifier: {detail.supplier.taxIdentifierType||'None'} {detail.supplier.taxIdentifierValue||''}</p><p>Payment terms: {detail.supplier.paymentTerms||'Not specified'}</p>{detail.supplier.internalNotes&&<p>Internal notes: {detail.supplier.internalNotes}</p>}<h4>Product mappings</h4>{detail.products.length?detail.products.map(item=><p key={item.productId}>{item.productName} ({item.sku}) · Supplier SKU {item.supplierSku||'—'} · {item.preferred?'Preferred':'Alternate'} · {item.active?'Active':'Inactive'}</p>):<p>No product mappings or PRODUCT_VIEW access.</p>}<h4>Audit history</h4>{detail.auditHistory.length?detail.auditHistory.map((item,index)=><p key={item.eventType+'-'+index}>{item.eventType} by {item.actor} · {item.reason} · {new Date(item.occurredAt).toLocaleString()}</p>):<p>No supplier audit events.</p>}<button type="button" className="secondary" onClick={()=>setDetail(undefined)}>Close details</button></section>}
  {showMapping&&detail&&<section aria-label="Supplier product mapping"><h3>Product SKU mappings — {detail.supplier.name}</h3>{canMap&&<form onSubmit={mapProduct}><label>Tenant product<select required value={mappingProduct} onChange={e=>setMappingProduct(e.target.value)}><option value="">Choose product</option>{products.map(item=><option key={item.id} value={item.id}>{item.name} ({item.sku})</option>)}</select></label><label>Supplier SKU<input maxLength={100} value={supplierSku} onChange={e=>setSupplierSku(e.target.value)}/></label><label><input type="checkbox" checked={preferred} onChange={e=>setPreferred(e.target.checked)}/> Preferred supplier for this product</label><label><input type="checkbox" checked={mappingActive} onChange={e=>setMappingActive(e.target.checked)}/> Mapping active</label><button disabled={busy||!mappingProduct}>Save product mapping</button></form>}{detail.products.length>0&&<div className="table-scroll"><table><caption>Current supplier product mappings</caption><thead><tr><th>Product</th><th>Supplier SKU</th><th>Preferred</th><th>Active</th><th>Action</th></tr></thead><tbody>{detail.products.map(item=><tr key={item.productId}><th scope="row">{item.productName} ({item.sku})</th><td>{item.supplierSku||'—'}</td><td>{item.preferred?'Yes':'No'}</td><td>{item.active?'Yes':'No'}</td><td><button type="button" onClick={()=>editMapping(item)}>Edit mapping</button></td></tr>)}</tbody></table></div>}<button type="button" className="secondary" onClick={()=>setShowMapping(false)}>Close mappings</button></section>}
 </section>;
}
