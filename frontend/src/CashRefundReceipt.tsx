import { useEffect, useState } from 'react';
import { api } from './api';
import { printDocument } from './printDocument';
import type { CashRefundView } from './CashRefunds';
import {useSession} from './session';
export default function CashRefundReceipt({value,disabled,onCopy}:{value:CashRefundView;disabled:boolean;onCopy:(value:CashRefundView)=>void}){
 const {account}=useSession();
 const canPrint=account?.permissions.includes('POS_REFUND_PRINT')??false;
 const [error,setError]=useState(''),[busy,setBusy]=useState(false),[print,setPrint]=useState(false);
 useEffect(()=>{if(print&&value.copy){printDocument('refund');setPrint(false);}},[print,value]);
 const mock=value.status==='MOCK_REFUNDED';
 return <section className="sale-receipt refund-receipt" aria-label={mock?'Mock original-tender refund':'Cash refund acknowledgement'}><h2>{value.copy?'COPY · ':''}{mock?'Mock original-tender refund':'Cash refund acknowledgement'}</h2><p>{value.id} · {value.status} · {value.method}</p><p>Original receipt {value.originalReceipt} · Return {value.returnId} · Order {value.orderId}</p><p>{mock?'Recorded by':'Paid by'} {value.cashier} · Session {value.sessionId} · {new Date(value.paidAt).toLocaleString()}</p><ul>{value.items.map(line=><li key={line.productId}>{line.name} × {line.quantity} · Net {Number(line.net).toFixed(2)} · Tax {Number(line.tax).toFixed(2)} · Refunded {Number(line.amount).toFixed(2)}</li>)}</ul><strong>{mock?'Simulated refund · No funds moved':'Cash refunded'} {Number(value.amount).toFixed(2)}</strong><p>{value.reason}</p><p>This acknowledgement is not a tax credit note. Original sale remains unchanged.</p>{error&&<p role="alert">{error}</p>}{canPrint&&<button disabled={disabled||busy} onClick={async()=>{setBusy(true);setError('');try{onCopy(await api(`/refunds/${value.id}/copy`,{}));setPrint(true);}catch(e){setError((e as Error).message);}finally{setBusy(false);}}}>Print refund copy</button>}</section>;
}
