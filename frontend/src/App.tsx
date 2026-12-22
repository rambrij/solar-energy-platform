import { useCallback, useEffect, useState } from 'react';
import { api, ApiError } from './api';
import CashDrawer from './CashDrawer';
import SessionStart from './SessionStart';
import ShiftClose from './ShiftClose';
import ShiftHistory from './ShiftHistory';
import ShiftReviews from './ShiftReviews';
import ReservedDrafts from './ReservedDrafts';
import Shell from './Shell';
import PromotionHistory from './PromotionHistory';
import OrderHistory from './OrderHistory';
import SalesInsights from './SalesInsights';
import RefundInsights from './RefundInsights';
import CashierSalesInsights from './CashierSalesInsights';
import VendorInvoiceRegister from './VendorInvoiceRegister';
import VendorTenantReports from './VendorTenantReports';
import { hasIssuedPosReceipt, type Receipt } from './types';
import SaleReceipt from './SaleReceipt';
import ReceiptPdfCopy from './ReceiptPdfCopy';
import {IssueGuestReceiptCode} from './GuestReceiptAccess';
import BillingBasket,{billEstimate,type SaleDiscounts} from './BillingBasket';
import {assessCash} from './cashTenderMath';
import PosCatalogue,{type PosProduct as Product} from './PosCatalogue';
import PosReturns from './PosReturns';
import CashRefunds, { refundStorageKey, type CashRefundView } from './CashRefunds';
import CashRefundReceipt from './CashRefundReceipt';
import { printDocument } from './printDocument';
import TerminalTenderReview from './TerminalTenderReview';
import StoreSettings from './StoreSettings';
import CategoryManager from './CategoryManager';
import ProductManager from './ProductManager';
import SolarPackageManager from './SolarPackageManager';
import StockReceiving from './StockReceiving';
import WarehouseTransfers from './WarehouseTransfers';
import SupplierManagement from './SupplierManagement';
import PurchaseOrderManagement from './PurchaseOrderManagement';
import VendorAccessAdmin from './VendorAccessAdmin';
import VendorCustomerCrm from './VendorCustomerCrm';
import VendorLeadInbox from './VendorLeadInbox';
import VendorSiteSurveys from './VendorSiteSurveys';
import VendorQuotations from './VendorQuotations';
import VendorProfile from './VendorProfile';
import ShipmentManagement from './ShipmentManagement';
import InstallationManagement from './InstallationManagement';
import CustomerInstallations from './CustomerInstallations';
import VendorServiceRequests from './VendorServiceRequests';
import VendorWarranties from './VendorWarranties';
import VendorWarrantyClaims from './VendorWarrantyClaims';
import VendorServiceVisits from './VendorServiceVisits';
import VendorOnlineReturns from './VendorOnlineReturns';
import BuyerDetailsForm,{type BuyerDetails} from './BuyerDetailsForm';
import {useSession} from './session';
import RouteOutlet, { useWorkspaceRoute } from './RouteOutlet';
import { navigateWorkspace } from './navigation';


export default function App() {
  const {account}=useSession();
  const effectivePermissions=account?.permissions??[];
  const has=(permission:string)=>effectivePermissions.includes(permission);
  const route=useWorkspaceRoute('pos');
  const canViewPos=has('POS_VIEW');
  const showSessionControls=canViewPos && ['checkout','current-sale','reserved-pos-checkout','register','pos-returns','cash-refunds'].includes(route);
  const canCreateSale=has('POS_SALE_CREATE');
  const canCompleteCashSale=['POS_SALE_CREATE','POS_TENDER_CASH_RECORD','POS_RECEIPT_VIEW'].every(has);
  const canApplyDiscount=has('POS_DISCOUNT_APPLY');
  const canViewPromotionHistory=has('POS_VIEW')&&has('CATALOG_PROMOTION_MANAGE')&&has('POS_DISCOUNT_APPROVE');
  const canReprintReceipt=has('POS_RECEIPT_REPRINT');
  const [refundPending,setRefundPending]=useState(()=>!!sessionStorage.getItem(refundStorageKey));
  const [refundReceipt,setRefundReceipt]=useState<CashRefundView>();
  const [promotionProduct,setPromotionProduct]=useState<number>();
  const [returnOrderId,setReturnOrderId]=useState('');
  function startReturn(id:string){setReturnOrderId(id);navigateWorkspace('pos','pos-returns');}
  const [printRequested,setPrintRequested]=useState(false),[catalogueRevision,setCatalogueRevision]=useState(0);
  const refreshProducts=useCallback((items:Product[])=>setProducts(previous=>previous.map(product=>items.find(item=>item.id===product.id)??product)),[]);
  const [buyer,setBuyer]=useState<BuyerDetails>();
  const [discounts,setDiscounts]=useState<SaleDiscounts>({linePercent:{},billPercent:0,reason:''});
  const [products,setProducts]=useState<Product[]>([]),[session,setSession]=useState(()=>sessionStorage.getItem('pos-session-v1')??'');
  const [cart,setCart]=useState<Record<number,number>>({}),[cash,setCash]=useState(''),[invoice,setInvoice]=useState(false);
  const [receiptError,setReceiptError]=useState('');
  const [receiptCopyReason,setReceiptCopyReason]=useState('');
  const [error,setError]=useState(''),[operationBusy,setBusy]=useState(false),[receipt,setReceipt]=useState<Receipt>();
  const [scanBusy,setScanBusy]=useState(false);
  const busy=operationBusy||scanBusy;
  const [closePending,setClosePending]=useState(()=>{
    const stored=sessionStorage.getItem('pos-session-v1');return !!stored&&!!sessionStorage.getItem(`pos-close-attempt-v1:${stored}`);
  });
  const [drawerRevision,setDrawerRevision]=useState(0),[movementPending,setMovementPending]=useState(()=>{
    const stored=sessionStorage.getItem('pos-session-v1');return !!stored&&!!sessionStorage.getItem(`pos-drawer-attempt-v1:${stored}`);
  });
  const [checkingSession,setCheckingSession]=useState(()=>!!sessionStorage.getItem('pos-session-v1'));
  const [sessionCheckFailed,setSessionCheckFailed]=useState(false),[checkRevision,setCheckRevision]=useState(0);
  const [sessionState,setSessionState]=useState('OPEN');
  const [reservedBlocked,setReservedBlocked]=useState(()=>{
    const stored=sessionStorage.getItem('pos-session-v1');return !!stored&&!!sessionStorage.getItem(`pos-reserved-attempt-v1:${stored}`);
  });
  const [pending,setPending]=useState<{key:string;body:unknown}|undefined>(()=>{
    try {
      const saved=JSON.parse(sessionStorage.getItem('pos-attempt-v1')??'null') as {key?:string;body?:Record<string,unknown>}|null;
      if(!saved?.key||!saved.body)return undefined;
      // Buyer details are deliberately never restored from shared cashier-device
      // storage. The in-memory attempt remains complete for the current tab.
      if('buyer' in saved.body)return undefined;
      return saved as {key:string;body:unknown};
    } catch {return undefined;}
  });
  function persistSaleRetry(attempt:{key:string;body:Record<string,unknown>}){
    const safeBody={...attempt.body};
    if(safeBody.buyer){
      safeBody.receiptRecoveryOnly=true;
      delete safeBody.buyer;
    }
    try{sessionStorage.setItem('pos-attempt-v1',JSON.stringify({key:attempt.key,body:safeBody}));return true;}
    catch{return false;}
  }

  useEffect(()=>{
    if(!canViewPos)return;
    const stored=sessionStorage.getItem('pos-session-v1');
    if(!stored){setCheckingSession(false);return;}
    let active=true;
    setCheckingSession(true);setSessionCheckFailed(false);
    api(`/sessions/${stored}`).then(details=>{
      if(!active)return;
      const hasAttempt=!!sessionStorage.getItem(refundStorageKey)||!!sessionStorage.getItem('pos-attempt-v1')||!!sessionStorage.getItem(`pos-drawer-attempt-v1:${stored}`)||!!sessionStorage.getItem(`pos-close-attempt-v1:${stored}`)||!!sessionStorage.getItem(`pos-reserved-attempt-v1:${stored}`);
      if(details.state==='CLOSED'&&!hasAttempt){
        sessionStorage.removeItem('pos-session-v1');setSession('');
        setError('Your previous session is closed. Open or resume a session below.');
      }else{
        setSessionState(details.state);
        setError(details.state==='CLOSED'?'This session is closed. Resolve saved attempts before choosing another session.':'');
      }
      setCheckingSession(false);
    }).catch(e=>{
      if(!active)return;
      const hasAttempt=!!sessionStorage.getItem(refundStorageKey)||!!sessionStorage.getItem('pos-attempt-v1')||!!sessionStorage.getItem(`pos-drawer-attempt-v1:${stored}`)||!!sessionStorage.getItem(`pos-close-attempt-v1:${stored}`)||!!sessionStorage.getItem(`pos-reserved-attempt-v1:${stored}`);
      if(e instanceof ApiError&&e.status===404&&!hasAttempt){
        sessionStorage.removeItem('pos-session-v1');setSession('');setCheckingSession(false);
        setError('The saved session is unavailable for your account. Choose an authorized session below.');
      }else{
        setSessionCheckFailed(true);
        setError('Could not verify your saved session. Check your login or connection and retry. Saved attempts have been kept.');
      }
    });
    return()=>{active=false;};
  },[canViewPos,checkRevision]);
  function activateSession(id:string,state='OPEN'){
    sessionStorage.setItem('pos-session-v1',id);setSession(id);setSessionState(state);setDiscounts({linePercent:{},billPercent:0,reason:''});setBuyer(undefined);
    setCheckingSession(false);setSessionCheckFailed(false);setError('');setCart({});setCash('');setProducts([]);
  }
  const saleLocked=refundPending||busy||!!pending||reservedBlocked||movementPending||closePending||sessionState!=='OPEN'||!canCreateSale;
  const invalidDiscounts=Object.values(discounts.linePercent).concat(discounts.billPercent).some(value=>!Number.isFinite(value)||value<0||value>100)||((discounts.billPercent>0||Object.values(discounts.linePercent).some(value=>value>0))&&!discounts.reason.trim());
  const invalidCart=invalidDiscounts||Object.entries(cart).some(([id,q])=>!Number.isInteger(q)||q<1||q>Math.min(10000,products.find(product=>product.id===Number(id))?.quantity??0));
  const cashReady=assessCash(cash,billEstimate(products,cart,discounts).total).status==='ready';
  function addProduct(product:Product){
    if(saleLocked||(!(product.id in cart)&&Object.keys(cart).length>=100))return false;
    const maximum=Math.min(10000,product.quantity);if((cart[product.id]??0)>=maximum)return false;
    setProducts(previous=>[...previous.filter(item=>item.id!==product.id),product]);
    setCart(previous=>({...previous,[product.id]:Math.min(maximum,(previous[product.id]??0)+1)}));return true;
  }
  async function reprintReceipt(original: Receipt, print: boolean) {
    if(!receiptCopyReason.trim())return;
    setBusy(true);
    try {
      const copy = await api(`/receipts/${encodeURIComponent(original.id)}/reprint`, {reason:receiptCopyReason.trim()});
      if (!hasIssuedPosReceipt(copy) || copy.copy !== true || copy.id !== original.id ||
          copy.branch_id !== original.branch_id || copy.receipt_number !== original.receipt_number ||
          copy.issued_at !== original.issued_at || copy.invoices.length !== original.invoices.length ||
          copy.invoices.some((invoice, index) => {
            const saved = original.invoices[index];
            return !invoice || invoice.invoice_number !== saved.invoice_number || invoice.issued_at !== saved.issued_at;
          })) {
        throw new Error('Reprint response did not match the original receipt and invoice. Retry the copy.');
      }
      displayReceipt(copy);
      setReceiptError('');
      if (print) setPrintRequested(true);
    } catch (error) {
      setReceiptError((error as Error).message);
    } finally {
      setBusy(false);
    }
  }
  useEffect(()=>{if(printRequested&&receipt?.copy){printDocument('sale');setPrintRequested(false);}},[printRequested,receipt]);
  function displayReceipt(value:Receipt){setReceiptCopyReason('');setReceipt(value);setReceiptError('');navigateWorkspace('pos','sale-receipt');}
  async function checkout() {
    if(!pending&&(invalidCart||!Object.keys(cart).length||!cashReady))return;
    const attempt=pending ?? {key:crypto.randomUUID(),body:{sessionId:session,items:Object.entries(cart).map(([id,quantity])=>({productId:Number(id),quantity})),cashReceived:cash,invoiceRequested:invoice,discounts,...(buyer?{buyer}:{})}};
    if(!persistSaleRetry(attempt as {key:string;body:Record<string,unknown>})){
      setError('Cannot save the safe sale retry details. No payment request was submitted.');
      return;
    }
    setPending(attempt);setBusy(true);setError('');
    try {
      const confirmed: Receipt = await api('/sales',attempt.body,attempt.key);
      if (!hasIssuedPosReceipt(confirmed) || confirmed.branch_id !== account?.branchId) {
        throw new Error('The server did not confirm the sale receipt.');
      }
      sessionStorage.removeItem('pos-attempt-v1');setPending(undefined);
      displayReceipt(confirmed);setCart({});setDiscounts({linePercent:{},billPercent:0,reason:''});setBuyer(undefined);
      setCash('');setDrawerRevision(value=>value+1);setProducts([]);setCatalogueRevision(value=>value+1);
    } catch(e) {
      if (!pending && e instanceof ApiError && [400,403,404,409].includes(e.status)) {
        sessionStorage.removeItem('pos-attempt-v1');setPending(undefined);
        setError(e.message+' Sale rejected. Check the session, stock and cash amounts before trying again.');
      } else {
        setError((attempt.body as {receiptRecoveryOnly?:boolean}).receiptRecoveryOnly
          ? 'No receipt was confirmed for this saved sale. Check again or ask a supervisor to reconcile it. Do not collect cash again.'
          : 'Sale outcome is unconfirmed. Retry uses the same sale key. Do not collect cash again.');
      }
    }finally{setBusy(false);}
  }
  return <Shell mode="pos">{showSessionControls&&<><div className="workspace-session-strip"><span className={`badge ${sessionState === 'OPEN' && session ? 'status-paid' : ''}`}>{checkingSession ? 'Verifying session' : session ? `Session ${sessionState}` : 'Register setup'}</span><span>{session ? 'Live pricing & shared inventory' : 'Walk-in billing · No customer account required'}</span>{session && !checkingSession && account && <span>Cashier {account.username}</span>}</div>
    {error && <p role="alert">{error}</p>}
    {pending && !error && !busy && <p role="status">A saved sale is awaiting confirmation. Open Current Bill to retry the original sale. Do not collect cash again.</p>}
    {checkingSession ? <section><p role="status">Checking saved cashier session…</p>{sessionCheckFailed&&<button onClick={()=>setCheckRevision(value=>value+1)}>Retry session check</button>}</section> : !session ? <SessionStart onSession={activateSession} requiredSessionId={(pending?.body as {sessionId?:string}|undefined)?.sessionId}/> : <>
      <div className="checkout-grid"><RouteOutlet id="checkout" mode="pos"><PosCatalogue key={session} locked={saleLocked} canCreateSale={canCreateSale} quantities={cart} revision={catalogueRevision} onProducts={refreshProducts} onPromotionHistory={canViewPromotionHistory?id=>{setPromotionProduct(id);navigateWorkspace('pos','promotion-history');}:undefined} onAdd={addProduct} onBusyChange={setScanBusy}/></RouteOutlet>
      <RouteOutlet id="current-sale" mode="pos" aliases={["reserved-pos-checkout"]}><section id="current-sale" className="sale-panel retail-bill-panel" aria-labelledby="sale-title"><div className="section-heading"><h2 id="sale-title">Current sale</h2><span className="badge">{Object.values(cart).reduce((sum, q) => sum + q, 0)} items</span></div>{!Object.keys(cart).length && <div className="empty-state"><p>Your next solar sale starts here.</p><small>Add products from the catalogue.</small></div>}<BillingBasket products={products} cart={cart} locked={saleLocked} onQuantity={(id,q)=>setCart(value=>({...value,[id]:q}))} onRemove={id=>{setDiscounts(value=>({...value,linePercent:Object.fromEntries(Object.entries(value.linePercent).filter(([key])=>key!==String(id)))}));setCart(value=>Object.fromEntries(Object.entries(value).filter(([key])=>key!==String(id))));setProducts(value=>value.filter(product=>product.id!==id));}} cash={cash} onCash={setCash} invoice={invoice} onInvoice={setInvoice} discounts={discounts} onDiscounts={canApplyDiscount?setDiscounts:undefined}/><BuyerDetailsForm value={buyer} locked={saleLocked} onChange={setBuyer}/>
      {canCompleteCashSale&&<button disabled={refundPending||busy||movementPending||closePending||reservedBlocked||(!pending&&(sessionState!=='OPEN'||invalidCart||!Object.keys(cart).length||!cashReady))} onClick={checkout}>{busy?'Checking sale…':pending?((pending.body as {receiptRecoveryOnly?:boolean}).receiptRecoveryOnly?'Check saved sale receipt':'Retry same sale'):'Complete cash sale'}</button>}
      <ReservedDrafts key={`drafts-${session}`} mode="pos" session={session} createDisabled={invalidCart||!canCreateSale} items={Object.entries(cart).map(([id,quantity])=>({productId:Number(id),quantity}))} invoiceRequested={invoice} discounts={discounts} buyer={buyer} disabled={refundPending||busy||!!pending||movementPending||closePending||sessionState!=='OPEN'} onBlocked={setReservedBlocked} onDraftCreated={()=>setBuyer(undefined)} onReceipt={(value,finalized)=>{displayReceipt(value);if(finalized){setDiscounts({linePercent:{},billPercent:0,reason:''});setBuyer(undefined);setCart({});setProducts([]);setCash('');setDrawerRevision(value=>value+1);}}} onStockChange={()=>{setCatalogueRevision(value=>value+1);}}/>
      </section></RouteOutlet></div><RouteOutlet id="register" mode="pos"><div className="operations-grid" id="register"><CashDrawer key={session} session={session} revision={drawerRevision} disabled={refundPending||busy||!!pending||closePending} readOnly={sessionState!=='OPEN'} onPendingChange={setMovementPending} onBusyChange={setBusy}/>
      <ShiftClose key={`close-${session}`} session={session} disabled={refundPending||busy||!!pending||movementPending||reservedBlocked} onStateChange={setSessionState} onPendingChange={setClosePending} onBusyChange={setBusy}/>
      </div></RouteOutlet>{sessionState!=='OPEN'&&<button disabled={refundPending||busy||!!pending||movementPending||closePending||reservedBlocked} onClick={()=>{sessionStorage.removeItem('pos-session-v1');setSession('');setError('');}}>Choose another session</button>}
    </>}
    </>}
    {receipt && <RouteOutlet id="sale-receipt" mode="pos"><SaleReceipt receipt={receipt} error={receiptError}>{canReprintReceipt&&<><label>Receipt copy reason <input maxLength={250} value={receiptCopyReason} disabled={busy} onChange={event=>setReceiptCopyReason(event.target.value)}/></label><button disabled={busy||!receiptCopyReason.trim()} onClick={()=>void reprintReceipt(receipt,false)}>Reprint copy</button></> }{account?.permissions.includes('POS_RETURN_CREATE') && <button className="secondary" disabled={busy} onClick={()=>startReturn(receipt.id)}>Start a stock return</button>}{canReprintReceipt&&<button className="print-receipt" disabled={busy||!receiptCopyReason.trim()} onClick={()=>void reprintReceipt(receipt,true)}>Print receipt copy</button>}{receipt.customer_id==null&&canReprintReceipt&&<IssueGuestReceiptCode key={receipt.id} orderId={receipt.id}/>}<ReceiptPdfCopy orderId={receipt.id} disabled={busy}/></SaleReceipt></RouteOutlet>}
    <RouteOutlet id="order-history" mode="pos"><OrderHistory mode="pos" onReturn={has('POS_RETURN_CREATE')?startReturn:undefined} onReceipt={has('POS_RECEIPT_VIEW')?value=>{displayReceipt(value);navigateWorkspace('pos','sale-receipt');}:undefined}/></RouteOutlet>
    <RouteOutlet id="pos-returns" mode="pos"><PosReturns session={session} sessionState={sessionState} disabled={refundPending||busy||!!pending||movementPending||closePending} initialOrderId={returnOrderId} refundedReturnId={refundReceipt?.returnId} recordedRefundStatus={refundReceipt?.status} onStockChange={()=>{setCatalogueRevision(value=>value+1);}}/></RouteOutlet>
    <RouteOutlet id="cash-refunds" mode="pos"><>
      <CashRefunds session={session} sessionState={sessionState} disabled={busy||!!pending||movementPending||closePending||reservedBlocked||checkingSession} onPendingChange={setRefundPending} onBusyChange={setBusy} onRecorded={value=>{setRefundReceipt(value);setDrawerRevision(previous=>previous+1);}} onExchangeReceipt={value=>{displayReceipt(value);setCatalogueRevision(previous=>previous+1);}}/>
      {refundReceipt&&<CashRefundReceipt value={refundReceipt} disabled={busy||refundPending} onCopy={setRefundReceipt}/>}
    </></RouteOutlet>
    <RouteOutlet id="promotion-history" mode="pos"><PromotionHistory initialProduct={promotionProduct} disabled={busy||checkingSession}/></RouteOutlet>
    <RouteOutlet id="sales-insights" mode="pos"><SalesInsights/></RouteOutlet>
    <RouteOutlet id="refund-insights" mode="pos"><RefundInsights/></RouteOutlet>
    <RouteOutlet id="cashier-sales-insights" mode="pos"><CashierSalesInsights/></RouteOutlet>
    <RouteOutlet id="vendor-invoices" mode="pos"><VendorInvoiceRegister/></RouteOutlet>
    <RouteOutlet id="vendor-reports" mode="pos"><VendorTenantReports/></RouteOutlet>
    <RouteOutlet id="shift-history" mode="pos"><ShiftHistory key={account?.membershipId} canReviewDrawer={has('POS_REPORT_VIEW')} revision={String(drawerRevision)} reopenStorageKey={account && has('POS_SESSION_REOPEN') ? `pos-shift-reopen:${account.tenantId}:${account.branchId}:${account.username}` : undefined}/></RouteOutlet>
    {account?.permissions.some(permission=>['PRODUCT_VIEW','PRODUCT_CREATE','PRODUCT_UPDATE'].includes(permission))&&<RouteOutlet id="category-management" mode="pos"><CategoryManager onChanged={()=>setCatalogueRevision(value=>value+1)}/></RouteOutlet>}
    {account?.permissions.some(permission=>['PRODUCT_VIEW','PRODUCT_CREATE','PRODUCT_UPDATE'].includes(permission))&&<RouteOutlet id="product-management" mode="pos"><ProductManager onChanged={()=>setCatalogueRevision(value=>value+1)}/></RouteOutlet>}
    {account?.permissions.some(permission=>['PRODUCT_VIEW','PRODUCT_CREATE','PRODUCT_UPDATE'].includes(permission))&&<RouteOutlet id="solar-package-management" mode="pos"><SolarPackageManager/></RouteOutlet>}
    {account?.permissions.some(permission=>['INVENTORY_RECEIVE','INVENTORY_VIEW'].includes(permission))&&<RouteOutlet id="stock-receiving" mode="pos"><StockReceiving key={`${account.username}:${account.tenantId}:${account.branchId}`} onChanged={()=>setCatalogueRevision(value=>value+1)}/></RouteOutlet>}
    {account?.permissions.some(permission=>['INVENTORY_TRANSFER','INVENTORY_VIEW'].includes(permission))&&<RouteOutlet id="warehouse-transfers" mode="pos"><WarehouseTransfers key={`${account.username}:${account.tenantId}:${account.branchId}`}/></RouteOutlet>}

    {account?.permissions.some(permission=>['SUPPLIER_VIEW','SUPPLIER_MANAGE'].includes(permission))&&<RouteOutlet id="supplier-management" mode="pos"><SupplierManagement/></RouteOutlet>}
    {account?.permissions.some(permission=>['PURCHASE_ORDER_VIEW','PURCHASE_ORDER_CREATE','PURCHASE_ORDER_UPDATE','PURCHASE_ORDER_SUBMIT','PURCHASE_ORDER_APPROVE','PURCHASE_ORDER_ORDER','PURCHASE_ORDER_RECEIVE','PURCHASE_ORDER_CANCEL'].includes(permission))&&<RouteOutlet id="purchase-order-management" mode="pos"><PurchaseOrderManagement/></RouteOutlet>}
    <RouteOutlet id="store-settings" mode="pos"><StoreSettings/></RouteOutlet>
    <RouteOutlet id="shift-reviews" mode="pos"><ShiftReviews/></RouteOutlet>
    <RouteOutlet id="role-management" mode="pos"><VendorAccessAdmin mode="roles"/></RouteOutlet>
    <RouteOutlet id="employee-management" mode="pos"><VendorAccessAdmin mode="employees"/></RouteOutlet>
    <RouteOutlet id="vendor-profile" mode="pos"><VendorProfile/></RouteOutlet>
    <RouteOutlet id="vendor-customer-crm" mode="pos"><VendorCustomerCrm/></RouteOutlet>
    {account && has('LEAD_VIEW') && <RouteOutlet id="vendor-enquiries" mode="pos">
      <VendorLeadInbox key={`${account.tenantId}:${account.username}:${has('LEAD_ASSIGN')}`}/>
    </RouteOutlet>}
    {has("LEAD_VIEW")&&<RouteOutlet id="vendor-site-surveys" mode="pos"><VendorSiteSurveys key={has("LEAD_ASSIGN")?"tenant-surveys":"assigned-surveys"}/></RouteOutlet>}
    {has("LEAD_VIEW")&&<RouteOutlet id="vendor-quotations" mode="pos"><VendorQuotations key={has("LEAD_ASSIGN")?"tenant-quotations":"assigned-quotations"}/></RouteOutlet>}
    <RouteOutlet id="shipment-management" mode="pos"><ShipmentManagement/></RouteOutlet>
    <RouteOutlet id="installation-management" mode="pos"><InstallationManagement/></RouteOutlet>
    <RouteOutlet id="service-requests" mode="pos"><VendorServiceRequests/></RouteOutlet>
    <RouteOutlet id="warranty-management" mode="pos"><VendorWarranties/></RouteOutlet>
    <RouteOutlet id="vendor-warranty-claims" mode="pos"><VendorWarrantyClaims/></RouteOutlet>
    <RouteOutlet id="vendor-service-visits" mode="pos"><VendorServiceVisits/></RouteOutlet>
    <RouteOutlet id="vendor-online-returns" mode="pos"><VendorOnlineReturns/></RouteOutlet>
    <RouteOutlet id="terminal-tender-review" mode="pos"><TerminalTenderReview onResolved={()=>setCatalogueRevision(value=>value+1)}/></RouteOutlet>
  </Shell>;
}
