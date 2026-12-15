import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {useSession} from './session';
import SplitTenderCheckout from './SplitTenderCheckout';
import {api} from './api';
vi.mock('./api',()=>({api:vi.fn(),ApiError:class extends Error{constructor(public status:number){super('Rejected');}}}));
vi.mock('./session',()=>({useSession:vi.fn()}));
beforeEach(()=>{vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{username:'cashier',tenantId:1,branchId:10,membershipId:'1:cashier',actorType:'VENDOR',permissions:['POS_SALE_CREATE','POS_TENDER_CASH_RECORD','POS_TENDER_EXTERNAL_RECORD'],availableActorTypes:['VENDOR']},error:null} as ReturnType<typeof useSession>);});
afterEach(()=>{cleanup();sessionStorage.clear();vi.resetAllMocks();});
const balance={orderId:'sale-1',orderStatus:'DRAFT',total:110,confirmed:0,remaining:110,splitEnabled:true,availableMethods:['CASH','UPI','CARD'],tenders:[]};
it('records partial cash with change and keeps sale unpaid',async()=>{
 const complete=vi.fn();vi.mocked(api).mockImplementation(async(_path,body)=>body?{...balance,confirmed:40,remaining:70,tenders:[{attemptId:'cash-1',method:'CASH',state:'CONFIRMED',amount:40}]}:balance);
 render(<SplitTenderCheckout orderId="sale-1" onComplete={complete} onBusyChange={vi.fn()}/>);fireEvent.click(screen.getByText('Load tender balance'));await screen.findByText('DRAFT · Paid 0.00 · Remaining 110.00');
 fireEvent.change(screen.getByLabelText('Amount applied'),{target:{value:'40'}});fireEvent.change(screen.getByLabelText('Tender cash received'),{target:{value:'50'}});fireEvent.click(screen.getByText('Record received cash'));
 await screen.findByText('DRAFT · Paid 40.00 · Remaining 70.00');expect(complete).not.toHaveBeenCalled();expect(api).toHaveBeenLastCalledWith('/sales/sale-1/tenders',{method:'CASH',appliedAmount:'40',cashReceived:'50'},expect.any(String));
});
it('blocks another charge while external tender outcome is unknown',async()=>{
 vi.mocked(api).mockResolvedValue({...balance,tenders:[{attemptId:'upi-1',method:'UPI',state:'UNKNOWN_RECONCILIATION_REQUIRED',amount:110}]});render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);fireEvent.click(screen.getByText('Load tender balance'));await screen.findByRole('alert');expect(screen.getByLabelText('Tender method').matches(':disabled')).toBe(true);expect(api).toHaveBeenCalledTimes(1);
});
it('uncertain tender retry retains the original operation key and body',async()=>{
 vi.mocked(api).mockResolvedValueOnce(balance).mockRejectedValueOnce(Error('Disconnected')).mockResolvedValueOnce({...balance,orderStatus:'PAID',confirmed:110,remaining:0});const complete=vi.fn();render(<SplitTenderCheckout orderId="sale-1" onComplete={complete} onBusyChange={vi.fn()}/>);fireEvent.click(screen.getByText('Load tender balance'));await screen.findByText('DRAFT · Paid 0.00 · Remaining 110.00');fireEvent.change(screen.getByLabelText('Amount applied'),{target:{value:'110'}});fireEvent.change(screen.getByLabelText('Tender cash received'),{target:{value:'110'}});fireEvent.click(screen.getByText('Record received cash'));fireEvent.click(await screen.findByText('Retry same tender'));await waitFor(()=>expect(complete).toHaveBeenCalledOnce());expect(vi.mocked(api).mock.calls[1]).toEqual(vi.mocked(api).mock.calls[2]);
});

it('allows only the remaining collection on an expired bill with confirmed funds',async()=>{
 vi.mocked(api).mockResolvedValue({...balance,confirmed:40,remaining:70,tenders:[{attemptId:'cash',method:'CASH',state:'CONFIRMED',amount:40}]});
 render(<SplitTenderCheckout orderId="sale-1" reservationExpired onComplete={vi.fn()} onBusyChange={vi.fn()}/>);fireEvent.click(screen.getByText('Load tender balance'));await screen.findByText(/confirmed funds retain this bill/);expect(screen.getByLabelText('Tender method').matches(':disabled')).toBe(false);
});
it('keeps an expired unpaid bill disabled after checking the saved balance',async()=>{
 vi.mocked(api).mockResolvedValue(balance);render(<SplitTenderCheckout orderId="sale-1" reservationExpired onComplete={vi.fn()} onBusyChange={vi.fn()}/>);fireEvent.click(screen.getByText('Load tender balance'));await screen.findByLabelText('Tender method');expect(screen.getByLabelText('Tender method').matches(':disabled')).toBe(true);
});


it('does not expose tender methods or retry without the matching operation permission',async()=>{
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{username:'cashier',tenantId:1,branchId:10,membershipId:'1:cashier',actorType:'VENDOR',permissions:['POS_SALE_CREATE'],availableActorTypes:['VENDOR']},error:null} as ReturnType<typeof useSession>);
 sessionStorage.setItem('pos-tender-command-v1:sale-1',JSON.stringify({key:'saved',body:{method:'CASH',appliedAmount:'110',cashReceived:'110'}}));
 vi.mocked(api).mockResolvedValue(balance);
 render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 expect(screen.queryByText('Retry same tender')).toBeNull();
 fireEvent.click(screen.getByText('Load tender balance'));
 await screen.findByText('DRAFT · Paid 0.00 · Remaining 110.00');
 expect(screen.queryByLabelText('Tender method')).toBeNull();
 expect(screen.queryByLabelText('Amount applied')).toBeNull();
 expect(screen.queryByText('Prepare vendor terminal tender')).toBeNull();
 expect(api).toHaveBeenCalledTimes(1);
});

it('offers only tender methods configured at the outlet',async()=>{
 vi.mocked(api).mockResolvedValue({...balance,availableMethods:['CASH','CARD']});
 render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Load tender balance'));
 await screen.findByRole('option',{name:'Vendor card terminal'});
 expect(screen.queryByRole('option',{name:'Vendor UPI / QR'})).toBeNull();
 expect(screen.getByRole('option',{name:'Cash'})).toBeTruthy();
});

it('uses bounded currency amounts and separates cash change from the applied amount',async()=>{
 vi.mocked(api).mockResolvedValue({...balance,total:8.18,remaining:8.18,splitEnabled:false});
 render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Load tender balance'));
 const applied=await screen.findByLabelText('Amount applied');
 const received=screen.getByLabelText('Tender cash received');
 const submit=screen.getByRole<HTMLButtonElement>('button',{name:'Record received cash'});
 fireEvent.change(applied,{target:{value:'8.180'}});
 fireEvent.change(received,{target:{value:'9.01'}});
 expect(submit.disabled).toBe(true);
 fireEvent.change(applied,{target:{value:'8.18'}});
 fireEvent.change(received,{target:{value:'1000000000000'}});
 expect(submit.disabled).toBe(true);
 fireEvent.change(received,{target:{value:'9.01'}});
 expect(screen.getByText('Change 0.83')).toBeTruthy();
 expect(submit.disabled).toBe(false);
});

it('requires a fresh tender balance after a refresh fails',async()=>{
 vi.mocked(api).mockResolvedValueOnce(balance).mockRejectedValueOnce(new Error('Offline')).mockResolvedValueOnce(balance);
 render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 const load=screen.getByRole('button',{name:'Load tender balance'});
 fireEvent.click(load);
 await screen.findByLabelText('Amount applied');
 fireEvent.click(load);
 await screen.findByText(/Tender status unavailable/);
 expect(screen.queryByLabelText('Amount applied')).toBeNull();
 fireEvent.click(load);
 await screen.findByLabelText('Amount applied');
});

it('requires and stores an opaque external terminal reference without confirming payment',async()=>{
 const tenderBalance={...balance,availableMethods:['UPI'],tenders:[]};
 const submitted={...tenderBalance,tenders:[{attemptId:'upi-opaque',method:'UPI',state:'PENDING_VERIFICATION',amount:110,reference:'bank-ref-20261215'}]};
 vi.mocked(api).mockImplementation(async(_path,body)=>body?submitted:tenderBalance);
 render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Load tender balance'));
 await screen.findByLabelText('Amount applied');
 expect(screen.getByLabelText('Vendor UPI / card-terminal reference')).toBeTruthy();
 fireEvent.change(screen.getByLabelText('Amount applied'),{target:{value:'110'}});
 const submit=screen.getByRole<HTMLButtonElement>('button',{name:'Record vendor terminal reference'});
 expect(submit.disabled).toBe(true);
 fireEvent.change(screen.getByLabelText('Vendor UPI / card-terminal reference'),{target:{value:'bank-ref-20261215'}});
 expect(submit.disabled).toBe(false);
 fireEvent.click(submit);
 await screen.findByText(/PENDING_VERIFICATION/);
 expect(api).toHaveBeenLastCalledWith('/sales/sale-1/tenders',{
  method:'UPI',appliedAmount:'110',providerReference:'bank-ref-20261215'
 },expect.any(String));
});

it('does not send an invalid or credential-like external reference',async()=>{
 vi.mocked(api).mockResolvedValue({...balance,availableMethods:['UPI']});
 render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Load tender balance'));
 await screen.findByLabelText('Amount applied');
 fireEvent.change(screen.getByLabelText('Amount applied'),{target:{value:'110'}});
 fireEvent.change(screen.getByLabelText('Vendor UPI / card-terminal reference'),{target:{value:'1234 5678 9012 3456'}});
 expect(screen.getByRole<HTMLButtonElement>('button',{name:'Record vendor terminal reference'}).disabled).toBe(true);
 expect(api).toHaveBeenCalledTimes(1);
});

it('offers provider reconciliation only when an opaque reference exists and refreshes tender state',async()=>{
 const unresolved={...balance,tenders:[{attemptId:'upi-unknown',method:'UPI',state:'UNKNOWN_RECONCILIATION_REQUIRED',amount:110,reference:'bank-ref-20261215'}]};
 const reconciled={...balance,orderStatus:'PAID',confirmed:110,remaining:0,tenders:[{...unresolved.tenders[0],state:'CONFIRMED'}]};
 let balanceReads=0;
 vi.mocked(api).mockImplementation(async(path)=>path.endsWith('/reconcile')?{}:path.endsWith('/tenders')?(++balanceReads===1?unresolved:reconciled):unresolved);
 render(<SplitTenderCheckout orderId="sale-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Load tender balance'));
 await screen.findByText(/UNKNOWN_RECONCILIATION_REQUIRED/);
 expect(screen.getByRole('button',{name:'Reconcile UPI provider status'}).matches(':disabled')).toBe(false);
 fireEvent.click(screen.getByRole('button',{name:'Reconcile UPI provider status'}));
 await screen.findByText(/PAID · Paid 110.00 · Remaining 0.00/);
 expect(api).toHaveBeenCalledWith('/sales/sale-1/tenders/upi-unknown/reconcile',{});
});
