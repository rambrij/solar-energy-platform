import {useEffect,useState,type FormEvent} from 'react';
import {ApiError,vendorApi} from './api';
import {useSession} from './session';

type Line={id:number;productId:number;productSku:string;productName:string;supplierSku:string|null;orderedQuantity:number;receivedQuantity:number;outstandingQuantity:number;unitPrice:number;notes:string|null};
type Audit={eventType:string;actor:string;reason:string;beforeState:string|null;afterState:string;occurredAt:string};
type Order={id:string;poNumber:string;status:string;supplierId:string;supplierName:string;branchId:number;destinationType:'BRANCH'|'WAREHOUSE';warehouseId:number|null;currency:string;expectedDeliveryDate:string|null;notes:string|null;createdBy:string;submittedBy:string|null;approvedBy:string|null;orderedBy:string|null;version:number;orderedQuantity:number;receivedQuantity:number;outstandingQuantity:number;createdAt:string;updatedAt:string;lines:Line[];auditHistory:Audit[]};
type Page={items:Order[];page:number;size:number;totalElements:number;totalPages:number};
type Supplier={id:string;name:string;status:string};
type Mapping={productId:number;sku:string;productName:string;supplierSku:string|null;preferred:boolean;active:boolean};
type Warehouse={id:number;code:string;name:string;active:boolean};
type DraftLine={productId:string;quantity:string;unitPrice:string;notes:string};
type ReceiptCommand={key:string;orderId:string;lineId:number;expectedVersion:number;quantity:number;reason:string;serialNumbers:string[]};
export default function PurchaseOrderManagement(){
 const {account}=useSession();
 const grants=account?.permissions??[];
 const canView=grants.includes('PURCHASE_ORDER_VIEW'),canCreate=grants.includes('PURCHASE_ORDER_CREATE')&&grants.includes('SUPPLIER_VIEW')&&grants.includes('PRODUCT_VIEW');
 const canUpdate=grants.includes('PURCHASE_ORDER_UPDATE'),canSubmit=grants.includes('PURCHASE_ORDER_SUBMIT');
 const canApprove=grants.includes('PURCHASE_ORDER_APPROVE'),canOrder=grants.includes('PURCHASE_ORDER_ORDER');
 const canReceive=grants.includes('PURCHASE_ORDER_RECEIVE')&&grants.includes('INVENTORY_RECEIVE'),canCancel=grants.includes('PURCHASE_ORDER_CANCEL');
 const [page,setPage]=useState<Page>(),[pageIndex,setPageIndex]=useState(0),[query,setQuery]=useState(''),[status,setStatus]=useState('');
 const [appliedQuery,setAppliedQuery]=useState(''),[appliedStatus,setAppliedStatus]=useState('');
 const [suppliers,setSuppliers]=useState<Supplier[]>([]),[warehouses,setWarehouses]=useState<Warehouse[]>([]);
 const [mappings,setMappings]=useState<Mapping[]>([]),[selected,setSelected]=useState<Order>();
 const [showCreate,setShowCreate]=useState(false),[editing,setEditing]=useState<Order>(),[showReceipt,setShowReceipt]=useState(false);
 const [supplierId,setSupplierId]=useState(''),[destinationType,setDestinationType]=useState<'BRANCH'|'WAREHOUSE'>('BRANCH'),[warehouseId,setWarehouseId]=useState('');
 const [expectedDeliveryDate,setExpectedDeliveryDate]=useState(''),[notes,setNotes]=useState(''),[reason,setReason]=useState('');
 const [lines,setLines]=useState<DraftLine[]>([{productId:'',quantity:'1',unitPrice:'0.00',notes:''}]);
 const [receiptLineId,setReceiptLineId]=useState(''),[receiptQuantity,setReceiptQuantity]=useState('1'),[receiptReason,setReceiptReason]=useState(''),[serialText,setSerialText]=useState('');
 const [pendingReceipt,setPendingReceipt]=useState<ReceiptCommand>(),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
 async function load(nextPage=0,nextQuery=appliedQuery,nextStatus=appliedStatus){
  if(!canView)return;setBusy(true);setError('');
  try{
   const response=await vendorApi('/purchase-orders?q='+encodeURIComponent(nextQuery)+'&status='+encodeURIComponent(nextStatus)+'&page='+nextPage+'&size=20');
   setPage(response);setPageIndex(nextPage);setAppliedQuery(nextQuery);setAppliedStatus(nextStatus);
  }catch(e){setError(e instanceof ApiError?e.message:'Purchase orders are unavailable.');}
  finally{setBusy(false);}
 }
 useEffect(()=>{if(canView)void load(0,'','');},[canView]);
 useEffect(()=>{if(canCreate){void vendorApi('/suppliers?page=0&size=100&status=ACTIVE').then(value=>setSuppliers(value.items??[])).catch(()=>setError('Supplier choices are unavailable; check SUPPLIER_VIEW.'));}
 },[canCreate]);
 useEffect(()=>{if(grants.includes('INVENTORY_VIEW'))void vendorApi('/inventory/warehouses').then(value=>setWarehouses(value??[])).catch(()=>setWarehouses([]));},[account?.membershipId]);
 async function openDetail(id:string){
  setBusy(true);setError('');
  try{const value=await vendorApi('/purchase-orders/'+encodeURIComponent(id));setSelected(value);setShowReceipt(false);}
  catch(e){setError(e instanceof ApiError?e.message:'Purchase-order detail and audit history are unavailable.');}
  finally{setBusy(false);}
 }
 async function chooseSupplier(id:string){
  setSupplierId(id);setLines([{productId:'',quantity:'1',unitPrice:'0.00',notes:''}]);setMappings([]);
  if(!id)return;
  try{const value=await vendorApi('/suppliers/'+encodeURIComponent(id)+'/products');setMappings(value.filter((x:Mapping)=>x.active));}
  catch(e){setError(e instanceof ApiError?e.message:'Active supplier product mappings are unavailable.');}
 }
 function startCreate(){
  setEditing(undefined);setSupplierId('');setDestinationType('BRANCH');setWarehouseId('');
  setExpectedDeliveryDate('');setNotes('');setReason('');setLines([{productId:'',quantity:'1',unitPrice:'0.00',notes:''}]);
  setSelected(undefined);setShowCreate(true);setError('');
 }
 function startEdit(value:Order){
  setEditing(value);setSupplierId(value.supplierId);setDestinationType(value.destinationType);setWarehouseId(value.warehouseId?String(value.warehouseId):'');
  setExpectedDeliveryDate(value.expectedDeliveryDate??'');setNotes(value.notes??'');setReason('');
  setLines(value.lines.map(x=>({productId:String(x.productId),quantity:String(x.orderedQuantity),unitPrice:String(x.unitPrice),notes:x.notes??''})));
  setSelected(undefined);setShowCreate(true);setMappings([]);
  void vendorApi('/suppliers/'+encodeURIComponent(value.supplierId)+'/products').then((items:Mapping[])=>setMappings(items.filter(x=>x.active))).catch(()=>setError('Active supplier product mappings are unavailable.'));
 }
 async function saveOrder(event:FormEvent){
  event.preventDefault();if(!canCreate&&!editing)return;
  if(destinationType==='WAREHOUSE'&&!warehouseId){setError('Choose a warehouse in your assigned branch.');return;}
  const payload={supplierId,destinationType,warehouseId:destinationType==='WAREHOUSE'?Number(warehouseId):null,
   expectedDeliveryDate:expectedDeliveryDate||null,notes:notes.trim()||null,reason:reason.trim(),
   expectedVersion:editing?.version??null,
   lines:lines.map(x=>({productId:Number(x.productId),quantity:Number(x.quantity),unitPrice:Number(x.unitPrice),notes:x.notes.trim()||null}))};
  if(payload.lines.some(x=>!x.productId||!Number.isInteger(x.quantity)||x.quantity<1||!Number.isFinite(x.unitPrice)||x.unitPrice<0)){
   setError('Every line needs a mapped product, positive whole quantity and non-negative unit price.');return;
  }
  setBusy(true);setError('');setNotice('');
  try{
   const saved=await vendorApi(editing?'/purchase-orders/'+encodeURIComponent(editing.id):'/purchase-orders',editing?'PUT':'POST',payload);
   setShowCreate(false);setEditing(undefined);setNotice(editing?'Draft purchase order updated.':'Purchase order created as Draft. No stock has been added.');await load(0,'','');await openDetail(saved.id);
  }catch(e){setError(e instanceof ApiError?e.message:'Purchase order could not be saved. Reload the draft and retry.');}
  finally{setBusy(false);}
 }
 async function transition(order:Order,action:'submit'|'approve'|'order'|'cancel'){
  const reasonText=action==='cancel'?'Cancelled before ordering by authorized user':action==='approve'?'Approved after independent review':action==='submit'?'Submitted for approval':'Marked as ordered';
  setBusy(true);setError('');setNotice('');
  try{
   const saved=await vendorApi('/purchase-orders/'+encodeURIComponent(order.id)+'/'+action,'POST',{expectedVersion:order.version,reason:reasonText});
   setNotice('Purchase order '+action+' completed. Inventory is unchanged until items are accepted.');setSelected(saved);await load(pageIndex,appliedQuery,appliedStatus);
  }catch(e){setError(e instanceof ApiError?e.message:'Purchase-order transition failed. Reload and retry against the latest version.');}
  finally{setBusy(false);}
 }
 function startReceipt(order:Order,line:Line){
  setShowReceipt(true);setReceiptLineId(String(line.id));setReceiptQuantity(String(Math.max(1,line.outstandingQuantity)));
  setReceiptReason('Supplier delivery accepted');setSerialText('');setPendingReceipt(undefined);
 }
 async function sendReceipt(command:ReceiptCommand){
  setBusy(true);setError('');setNotice('');setPendingReceipt(command);
  try{
   const saved=await vendorApi('/purchase-orders/'+encodeURIComponent(command.orderId)+'/receipts','POST',{
    expectedVersion:command.expectedVersion,lineId:command.lineId,quantity:command.quantity,reason:command.reason,serialNumbers:command.serialNumbers
   },command.key);
   setPendingReceipt(undefined);setSelected(saved);setShowReceipt(false);setNotice('Receipt accepted through inventory receiving. '+saved.status+' is the purchase-order status.');await load(pageIndex,appliedQuery,appliedStatus);
  }catch(e){setError(e instanceof ApiError?e.message:'Receipt outcome is uncertain. Retry the exact same saved command; do not re-enter the delivery.');}
  finally{setBusy(false);}
 }
 const canApproveThis=(order:Order)=>canApprove&&order.status==='SUBMITTED'&&order.createdBy!==account?.username&&order.submittedBy!==account?.username;
 if(!canView&&!canCreate)return <section aria-label="Purchase orders"><h2>Purchase Orders</h2><p>PURCHASE_ORDER_VIEW or PURCHASE_ORDER_CREATE permission is required.</p></section>;
 return <section aria-label="Purchase order management" aria-busy={busy}>
  <header><h2>Purchase Orders</h2><p>Track procurement intent from Draft through receipt. Inventory changes only after an authorized receipt is accepted.</p></header>
  {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
  {canCreate&&!showCreate&&<button type="button" disabled={busy} onClick={startCreate}>Create Purchase Order</button>}
  {showCreate&&<form onSubmit={saveOrder} aria-label={editing?'Edit draft purchase order':'Create purchase order'}>
   <h3>{editing?'Edit draft purchase order':'Create purchase order'}</h3>
   <label>Supplier<select autoFocus required value={supplierId} onChange={e=>void chooseSupplier(e.target.value)}><option value="">Choose active supplier</option>{suppliers.map(s=><option key={s.id} value={s.id}>{s.name}</option>)}</select></label>
   <label>Stock destination<select value={destinationType} onChange={e=>setDestinationType(e.target.value as 'BRANCH'|'WAREHOUSE')}><option value="BRANCH">Assigned branch</option><option value="WAREHOUSE" disabled={!warehouses.some(x=>x.active)}>Warehouse</option></select></label>
   {destinationType==='WAREHOUSE'&&<label>Warehouse<select required value={warehouseId} onChange={e=>setWarehouseId(e.target.value)}><option value="">Choose warehouse</option>{warehouses.filter(x=>x.active).map(w=><option key={w.id} value={w.id}>{w.code} — {w.name}</option>)}</select></label>}
   <label>Expected delivery date<input type="date" value={expectedDeliveryDate} onChange={e=>setExpectedDeliveryDate(e.target.value)}/></label>
   <label>Notes<textarea rows={2} maxLength={2000} value={notes} onChange={e=>setNotes(e.target.value)}/></label>
   <h4>Product lines</h4>
   {lines.map((line,index)=><fieldset key={index}><legend>Line {index+1}</legend>
    <label>Mapped product<select required value={line.productId} onChange={e=>setLines(lines.map((x,i)=>i===index?{...x,productId:e.target.value}:x))}><option value="">Choose supplier product</option>{mappings.map(x=><option key={x.productId} value={x.productId}>{x.productName} ({x.sku}){x.supplierSku?' — '+x.supplierSku:''}</option>)}</select></label>
    <label>Ordered quantity<input type="number" min="1" max="1000000" step="1" required value={line.quantity} onChange={e=>setLines(lines.map((x,i)=>i===index?{...x,quantity:e.target.value}:x))}/></label>
    <label>Approved unit price<input type="number" min="0" step="0.01" required value={line.unitPrice} onChange={e=>setLines(lines.map((x,i)=>i===index?{...x,unitPrice:e.target.value}:x))}/></label>
    <label>Line notes<input maxLength={500} value={line.notes} onChange={e=>setLines(lines.map((x,i)=>i===index?{...x,notes:e.target.value}:x))}/></label>
    {lines.length>1&&<button type="button" className="secondary" onClick={()=>setLines(lines.filter((_,i)=>i!==index))}>Remove line</button>}
   </fieldset>)}
   <button type="button" className="secondary" disabled={lines.length>=100} onClick={()=>setLines([...lines,{productId:'',quantity:'1',unitPrice:'0.00',notes:''}])}>Add product line</button>
   <label>Reason<input required maxLength={500} value={reason} onChange={e=>setReason(e.target.value)}/></label>
   <button disabled={busy||!supplierId||!reason.trim()||!lines.length}>{editing?'Save draft':'Create Draft'}</button>
   <button type="button" className="secondary" disabled={busy} onClick={()=>setShowCreate(false)}>Cancel</button>
  </form>}
  {canView&&<>
   <form onSubmit={e=>{e.preventDefault();void load(0,query.trim(),status);}}>
    <label>Search purchase orders<input type="search" maxLength={100} value={query} onChange={e=>setQuery(e.target.value)} placeholder="PO number or supplier"/></label>
    <label>Lifecycle status<select value={status} onChange={e=>setStatus(e.target.value)}><option value="">All statuses</option>{['DRAFT','SUBMITTED','APPROVED','ORDERED','PARTIALLY_RECEIVED','CLOSED','CANCELLED'].map(x=><option key={x}>{x}</option>)}</select></label>
    <button disabled={busy}>Search purchase orders</button>
   </form>
   {page?.items.length===0&&<p>No purchase orders match the selected filters.</p>}
   {page&&<div className="table-scroll"><table><caption>Purchase order register</caption><thead><tr><th>PO number</th><th>Supplier</th><th>Status</th><th>Destination</th><th>Ordered</th><th>Received</th><th>Outstanding</th><th>Actions</th></tr></thead><tbody>
    {page.items.map(order=><tr key={order.id}><th scope="row">{order.poNumber}</th><td>{order.supplierName}</td><td>{order.status}</td><td>{order.destinationType==='WAREHOUSE'?'Warehouse #'+order.warehouseId:'Branch #'+order.branchId}</td><td>{order.orderedQuantity}</td><td>{order.receivedQuantity}</td><td>{order.outstandingQuantity}</td><td><button type="button" disabled={busy} onClick={()=>void openDetail(order.id)}>View details</button></td></tr>)}
   </tbody></table></div>}
   {page&&page.totalPages>1&&<nav aria-label="Purchase order pages" className="pagination-controls"><button type="button" disabled={busy||pageIndex===0} onClick={()=>void load(pageIndex-1)}>Previous</button><span>Page {pageIndex+1} of {page.totalPages}</span><button type="button" disabled={busy||pageIndex+1>=page.totalPages} onClick={()=>void load(pageIndex+1)}>Next</button></nav>}
  </>}
  {selected&&<section aria-label="Purchase order details"><h3>{selected.poNumber} — {selected.status}</h3><p>Supplier: {selected.supplierName}</p><p>Destination: {selected.destinationType==='WAREHOUSE'?'Warehouse #'+selected.warehouseId:'Branch #'+selected.branchId}</p><p>Ordered: {selected.orderedQuantity} · Received: {selected.receivedQuantity} · Outstanding: {selected.outstandingQuantity} · Currency: {selected.currency}</p>{selected.expectedDeliveryDate&&<p>Expected delivery: {selected.expectedDeliveryDate}</p>}{selected.notes&&<p>{selected.notes}</p>}
   <div className="table-scroll"><table><caption>Purchase order line items</caption><thead><tr><th>Product</th><th>Ordered</th><th>Received</th><th>Outstanding</th><th>Unit price</th><th>Action</th></tr></thead><tbody>{selected.lines.map(line=><tr key={line.id}><th scope="row">{line.productName} ({line.productSku})</th><td>{line.orderedQuantity}</td><td>{line.receivedQuantity}</td><td>{line.outstandingQuantity}</td><td>{selected.currency} {Number(line.unitPrice).toFixed(2)}</td><td>{canReceive&&['ORDERED','PARTIALLY_RECEIVED'].includes(selected.status)&&line.outstandingQuantity>0&&<button type="button" disabled={busy} onClick={()=>startReceipt(selected,line)}>Receive Items</button>}</td></tr>)}</tbody></table></div>
   {canUpdate&&selected.status==='DRAFT'&&<button type="button" disabled={busy} onClick={()=>startEdit(selected)}>Edit draft</button>}
   {canSubmit&&selected.status==='DRAFT'&&<button type="button" disabled={busy} onClick={()=>void transition(selected,'submit')}>Submit</button>}
   {canApproveThis(selected)&&<button type="button" disabled={busy} onClick={()=>void transition(selected,'approve')}>Approve</button>}
   {canOrder&&selected.status==='APPROVED'&&<button type="button" disabled={busy} onClick={()=>void transition(selected,'order')}>Mark Ordered</button>}
   {canCancel&&['DRAFT','SUBMITTED','APPROVED'].includes(selected.status)&&<button type="button" className="secondary" disabled={busy} onClick={()=>void transition(selected,'cancel')}>Cancel Purchase Order</button>}
   <h4>Audit history</h4>{selected.auditHistory.length?selected.auditHistory.map((event,index)=><p key={event.eventType+'-'+index}>{event.eventType} by {event.actor} · {event.reason} · {new Date(event.occurredAt).toLocaleString()}</p>):<p>No audit events recorded.</p>}
   <button type="button" className="secondary" onClick={()=>{setSelected(undefined);setShowReceipt(false);}}>Close details</button>
  </section>}
  {showReceipt&&selected&&<section aria-label="Receive purchase order items"><h3>Receive Items — {selected.poNumber}</h3><p>Accepted quantities are posted through the existing stock receiving service. Rejected or unacknowledged commands must be retried with the same key.</p>
   <form onSubmit={e=>{e.preventDefault();const line=selected.lines.find(x=>String(x.id)===receiptLineId);if(!line)return;const serialNumbers=serialText.split(/[\n,]/).map(x=>x.trim()).filter(Boolean);if(new Set(serialNumbers.map(x=>x.toUpperCase())).size!==serialNumbers.length){setError('Duplicate serial numbers are not allowed.');return;}const command=pendingReceipt??{key:crypto.randomUUID(),orderId:selected.id,lineId:line.id,expectedVersion:selected.version,quantity:Number(receiptQuantity),reason:receiptReason.trim(),serialNumbers};void sendReceipt(command);}}>
    <label>Purchase-order line<select autoFocus required value={receiptLineId} onChange={e=>setReceiptLineId(e.target.value)}>{selected.lines.filter(x=>x.outstandingQuantity>0).map(x=><option key={x.id} value={x.id}>{x.productName} — outstanding {x.outstandingQuantity}</option>)}</select></label>
    <label>Quantity received<input type="number" min="1" max="1000000" step="1" required value={receiptQuantity} onChange={e=>setReceiptQuantity(e.target.value)}/></label>
    <label>Reason<input required maxLength={250} value={receiptReason} onChange={e=>setReceiptReason(e.target.value)}/></label>
    <label>Serial numbers (required for serial-tracked products)<textarea rows={3} maxLength={13000} value={serialText} onChange={e=>setSerialText(e.target.value)} placeholder="One serial per line or comma-separated"/></label>
    <button disabled={busy||!receiptLineId||!Number.isInteger(Number(receiptQuantity))||Number(receiptQuantity)<1||!receiptReason.trim()}>{pendingReceipt?'Retry same receipt':'Accept receipt'}</button>
    <button type="button" className="secondary" disabled={busy} onClick={()=>setShowReceipt(false)}>Close</button>
   </form>
  </section>}
 </section>;
}
