import BuyerSnapshotView from './BuyerSnapshotView';
import type {ReactNode} from 'react';
import type {Receipt} from './types';
const money=(value:number)=>Number(value).toFixed(2);
export default function SaleReceipt({receipt,error,children}:{receipt:Receipt;error?:string;children?:ReactNode}){
 const exchange=receipt.exchange_return_id;
 const difference=Number(receipt.exchange_difference??0);
 const seller=receipt.receipt_seller_name??receipt.invoices[0]?.seller_name;
 const outlet=receipt.receipt_outlet_name??receipt.invoices[0]?.outlet_name;
 const stamp=receipt.issued_at==null?null:new Date(receipt.issued_at);const issued=stamp&&!Number.isNaN(stamp.getTime())?stamp:null;
 return <section id="sale-receipt" className="sale-receipt structured-receipt" aria-label="Sale receipt"><header className="receipt-heading"><div><span className="eyebrow">{exchange?'Mock exchange receipt':'Vendor sale receipt'}</span><h2>{receipt.copy?'COPY · ':''}Receipt {receipt.branch_id}/{receipt.receipt_number}</h2><strong>{seller??'Seller name not recorded'}</strong><p>{outlet??'Outlet name not recorded'}</p></div><span className="badge">{receipt.copy?'Audited copy':'Original'}</span></header><dl className="receipt-meta"><div><dt>Sale reference</dt><dd>{receipt.id}</dd></div><div><dt>Issued</dt><dd>{issued?<time dateTime={issued.toISOString()}>{issued.toLocaleString()} local time</time>:'Issue time not recorded'}</dd></div><div><dt>Channel / tender</dt><dd>Walk-in · {receipt.payment_mode==='MOCK'?'MOCK '+(receipt.payment_method?.startsWith('MOCK_')?receipt.payment_method.slice(5):receipt.payment_method)+' (no funds collected)':receipt.payment_mode==='LIVE'?'LIVE '+receipt.payment_method:(receipt.payment_method??'Cash')}</dd></div></dl>{error&&<p className="receipt-error" role="alert">{error}</p>}
 <BuyerSnapshotView buyer={receipt.buyer}/>
 {receipt.payment_reference&&<p>Terminal payment reference: {receipt.payment_reference}</p>}
 <div className="receipt-table-scroll" role="region" aria-label="Receipt item table" tabIndex={0}><table className="receipt-table"><caption>Saved sale lines · Unit amounts before tax</caption><thead><tr><th scope="col">Item</th><th scope="col">Qty</th><th scope="col">Unit price</th><th scope="col">Discount</th><th scope="col">Tax</th><th scope="col">Line total</th></tr></thead><tbody>{receipt.items.map((line,index)=><tr key={index}><th scope="row">{line.name}{line.description&&<div className="line-description">{line.description}</div>}</th><td>{line.quantity}</td><td>{money(line.price)}</td><td>{line.discount==null?'Not recorded':money(line.discount)}</td><td>{money(line.tax)} <small>({line.tax_rate}%)</small></td><td>{money(line.total)}</td></tr>)}</tbody></table></div>
 {receipt.tenders&&<section aria-label="Confirmed sale tenders"><h3>Payments</h3><ul>{receipt.tenders.map((tender,index)=><li key={index}>{tender.method} · Applied {money(tender.appliedAmount)} of order total {money(tender.orderTotal)}{tender.cashReceived>0&&<> · Cash received {money(tender.cashReceived)} · Change {money(tender.changeGiven)}</>}{tender.reference&&<> · {tender.reference}</>}{tender.paymentMode==='MOCK'&&<> · MOCK (no funds collected)</>}{tender.collectedBy&&<> · Collected by {tender.collectedBy}</>}{tender.collectedAt&&<> · {new Date(tender.collectedAt).toLocaleString()}</>}</li>)}</ul></section>}
 {exchange?<dl className="receipt-tender">
   <div><dt>Original return</dt><dd>{exchange}</dd></div>
   <div><dt>Replacement total</dt><dd>{money(receipt.total)}</dd></div>
   <div><dt>Return credit</dt><dd>{money(receipt.exchange_credit??0)}</dd></div>
   <div><dt>{difference>0?'Mock collection':difference<0?'Mock refund':'Price difference'}</dt><dd>{money(Math.abs(difference))}</dd></div>
  </dl>:<dl className="receipt-tender"><div className="receipt-total"><dt>Total paid</dt><dd>{money(receipt.total)}</dd></div><div><dt>Cash received</dt><dd>{money(receipt.cash_received)}</dd></div><div><dt>Change given</dt><dd>{money(receipt.change_given)}</dd></div></dl>}
 {receipt.invoices.length>0?<section className="receipt-invoices" aria-label="Linked tax invoices">
   <h3>{receipt.copy?'Linked tax invoice copy':'Linked tax invoice'}</h3>
   {receipt.invoices.map(invoice=>{
     const issuedAt=invoice.issued_at==null?null:new Date(invoice.issued_at);
     return <div key={invoice.invoice_number}>
       <p>{receipt.copy?'COPY · ':''}Tax invoice {invoice.invoice_number} · {invoice.seller_name} · {invoice.outlet_name}</p>
       {issuedAt&&!Number.isNaN(issuedAt.getTime())&&<p>Invoice issued <time dateTime={issuedAt.toISOString()}>{issuedAt.toLocaleString()}</time></p>}
     </div>;
   })}
 </section>:<p className="receipt-note">No tax invoice is linked to this receipt. Tax-invoice requirements remain governed by approved vendor configuration.</p>}
 {(!seller||!outlet)&&<p className="receipt-note">Historical seller/outlet identity is incomplete. Current vendor names are not substituted into old receipts.</p>}<p className="receipt-note">Amounts are saved sale facts. Promotion discounts are already included in unit prices and totals. A copy retains the original receipt identity; generating or opening print does not prove physical printing.</p><div className="receipt-actions">{children}</div></section>;
}
