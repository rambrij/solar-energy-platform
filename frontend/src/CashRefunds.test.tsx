import { cleanup,fireEvent,render,screen,waitFor } from '@testing-library/react';
import { afterEach,beforeEach,expect,it,vi } from 'vitest';
import CashRefunds,{refundStorageKey,type CashRefundView} from './CashRefunds';
import CashRefundReceipt from './CashRefundReceipt';
import { api,ApiError } from './api';
import {useSession} from './session';
vi.mock('./session',()=>({useSession:vi.fn()}));
vi.mock('./api',async original=>({...await original<typeof import('./api')>(),api:vi.fn()}));
const quote={returnId:'return-1',orderId:'order-1',originalReceipt:'1/7',sessionId:'shift-1',amount:110,drawerCash:200,enoughCash:true,quoteHash:'a'.repeat(64),items:[{productId:1,name:'Panel',quantity:1,net:100,tax:10,amount:110}],message:'Original discounted sale values'};
const paid:CashRefundView={...quote,id:'refund-1',branchId:'1',cashier:'manager',reason:'Goods returned',paidAt:'2026-11-13T09:00:00Z',method:'CASH',status:'PAID',copy:false};
const props={session:'shift-1',sessionState:'OPEN',disabled:false,onPendingChange:vi.fn(),onBusyChange:vi.fn(),onRecorded:vi.fn()};
beforeEach(()=>{vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{username:'test-user',tenantId:1,branchId:1,membershipId:'1:test-user',actorType:'VENDOR',permissions:['POS_REFUND_VIEW','POS_REFUND_APPROVE','POS_REFUND_CASH_RECORD','POS_REFUND_PRINT'],availableActorTypes:['VENDOR']},error:null} as ReturnType<typeof useSession>);});
afterEach(()=>{cleanup();vi.resetAllMocks();sessionStorage.clear();});
async function review(){fireEvent.change(screen.getByLabelText('Inspected return ID'),{target:{value:'return-1'}});fireEvent.click(screen.getByText('Calculate cash refund'));await screen.findByText('Review original receipt 1/7');fireEvent.change(screen.getByLabelText('Cash refund reason'),{target:{value:'Goods returned'}});}
it('requires exact server quote and independent cash confirmation before posting',async()=>{
 vi.mocked(api).mockImplementation(async (_path,body)=>body?paid:quote);render(<CashRefunds {...props}/>);expect(api).not.toHaveBeenCalled();await review();
 expect((screen.getByText('Approve & record cash handover') as HTMLButtonElement).disabled).toBe(true);
 fireEvent.click(screen.getByLabelText(/I independently approve/));fireEvent.click(screen.getByText('Approve & record cash handover'));
 await waitFor(()=>expect(props.onRecorded).toHaveBeenCalledWith(paid));
 expect(api).toHaveBeenCalledWith('/refunds',{returnId:'return-1',sessionId:'shift-1',reason:'Goods returned',quoteHash:quote.quoteHash,confirmation:'CASH_HANDED_TO_BUYER'},expect.any(String));expect(sessionStorage.getItem(refundStorageKey)).toBeNull();
});
it('preserves exact retry through uncertain response and closed session without offering discard',async()=>{
 vi.mocked(api).mockImplementation(async (_path,body)=>{if(body)return {...paid,amount:100};return quote;});const view=render(<CashRefunds {...props}/>);await review();fireEvent.click(screen.getByLabelText(/I independently approve/));fireEvent.click(screen.getByText('Approve & record cash handover'));await screen.findByText(/Refund acknowledgement does not match/);expect(props.onRecorded).not.toHaveBeenCalled();
 const attempt=JSON.parse(sessionStorage.getItem(refundStorageKey)!);expect(attempt.safeToDiscard).toBe(false);view.unmount();
 vi.mocked(api).mockRejectedValue(new ApiError(403));render(<CashRefunds {...props} session='other-shift' sessionState='CLOSED' disabled/>);fireEvent.click(screen.getByText('Retry same cash refund'));
 await waitFor(()=>expect(api).toHaveBeenLastCalledWith('/refunds',attempt.body,attempt.key));await screen.findByRole('alert');expect(screen.queryByText('Discard rejected refund attempt')).toBeNull();expect(JSON.parse(sessionStorage.getItem(refundStorageKey)!).safeToDiscard).toBe(false);
});
it('requires physical no-cash reconciliation to discard a definite first rejection',async()=>{
 vi.mocked(api).mockImplementation(async (_path,body)=>{if(body)throw new ApiError(409);return quote;});render(<CashRefunds {...props}/>);await review();fireEvent.click(screen.getByLabelText(/I independently approve/));fireEvent.click(screen.getByText('Approve & record cash handover'));
 await screen.findByText('Discard rejected refund attempt');expect((screen.getByText('Discard rejected refund attempt') as HTMLButtonElement).disabled).toBe(true);fireEvent.click(screen.getByLabelText(/I reconciled the rejection/));fireEvent.click(screen.getByText('Discard rejected refund attempt'));expect(sessionStorage.getItem(refundStorageKey)).toBeNull();
});
it('recovers paid refund and requires cash reconciliation acknowledgement to unlock',async()=>{
 sessionStorage.setItem(refundStorageKey,JSON.stringify({key:'saved-key',body:{returnId:'return-1',sessionId:'shift-1',reason:'Goods returned',quoteHash:quote.quoteHash,confirmation:'CASH_HANDED_TO_BUYER'},safeToDiscard:false}));vi.mocked(api).mockResolvedValue(paid);render(<CashRefunds {...props} disabled/>);fireEvent.click(screen.getByText('Recover paid refund'));await screen.findByText(/Recorded PAID refund/);expect(sessionStorage.getItem(refundStorageKey)).not.toBeNull();fireEvent.click(screen.getByText('Acknowledge recorded refund & cash reconciliation'));expect(sessionStorage.getItem(refundStorageKey)).toBeNull();expect(props.onRecorded).toHaveBeenCalledWith(paid);
});
it('keeps an uncertain mock refund locked if recovery finds a cash payout',async()=>{
 const body={returnId:'return-1',sessionId:'shift-1',reason:'Goods returned',quoteHash:quote.quoteHash,confirmation:'SIMULATE_ORIGINAL_TENDER'};
 sessionStorage.setItem(refundStorageKey,JSON.stringify({key:'saved-key',body,safeToDiscard:false}));
 vi.mocked(api).mockResolvedValue(paid);
 render(<CashRefunds {...props} disabled/>);
 fireEvent.click(screen.getByText('Recover paid refund'));
 await screen.findByText(/Refund record does not match/);
 expect(screen.queryByText(/Acknowledge recorded refund/)).toBeNull();
 expect(sessionStorage.getItem(refundStorageKey)).not.toBeNull();
 expect(props.onRecorded).not.toHaveBeenCalled();
});
it('does not offer payout from insufficient drawer funds',async()=>{
 vi.mocked(api).mockResolvedValue({...quote,enoughCash:false,drawerCash:50});render(<CashRefunds {...props}/>);await review();fireEvent.click(screen.getByLabelText(/I independently approve/));expect((screen.getByText('Approve & record cash handover') as HTMLButtonElement).disabled).toBe(true);
});
it('audits refund copy before printing only the refund document',async()=>{
 const print=vi.spyOn(window,'print').mockImplementation(()=>{expect(document.body.dataset.printDocument).toBe('refund');});vi.mocked(api).mockResolvedValue({...paid,copy:true});let current=paid;
 const view=render(<CashRefundReceipt value={current} disabled={false} onCopy={value=>{current=value;view.rerender(<CashRefundReceipt value={current} disabled={false} onCopy={()=>{}}/>);}}/>);fireEvent.click(screen.getByText('Print refund copy'));await waitFor(()=>expect(print).toHaveBeenCalledTimes(1));expect(api).toHaveBeenCalledWith('/refunds/refund-1/copy',{});expect(document.body.dataset.printDocument).toBeUndefined();print.mockRestore();
});

it('keeps unreadable saved handover locked instead of starting a replacement payout',async()=>{
 sessionStorage.setItem(refundStorageKey,'{broken');render(<CashRefunds {...props}/>);expect(screen.getByRole('alert').textContent).toContain('cannot be read');expect(props.onPendingChange).toHaveBeenCalledWith(true);expect((screen.getByText('Calculate cash refund') as HTMLButtonElement).disabled).toBe(true);expect(api).not.toHaveBeenCalled();
});

it('opening a matching journal acknowledgement does not clear an uncertain handover automatically',async()=>{
 const body={returnId:'return-1',sessionId:'shift-1',reason:'Goods returned',quoteHash:quote.quoteHash,confirmation:'CASH_HANDED_TO_BUYER'};sessionStorage.setItem(refundStorageKey,JSON.stringify({key:'saved-key',body,safeToDiscard:false}));
 vi.mocked(api).mockImplementation(async path=>path.startsWith('/refunds/history?')?{branchId:1,from:'2026-11-12',to:'2026-11-13',page:0,size:12,totalElements:1,totalPages:1,items:[paid]}:paid);render(<CashRefunds {...props}/>);fireEvent.click(screen.getByText('Load cash refund journal'));fireEvent.click(await screen.findByText('Open refund refund-1'));await screen.findByText(/Recorded PAID refund/);expect(sessionStorage.getItem(refundStorageKey)).not.toBeNull();expect(props.onRecorded).not.toHaveBeenCalled();fireEvent.click(screen.getByText('Acknowledge recorded refund & cash reconciliation'));expect(props.onRecorded).toHaveBeenCalledWith(paid);expect(sessionStorage.getItem(refundStorageKey)).toBeNull();
});


it('separates refund-view recovery from refund approval and cash-record grants',()=>{
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{username:'viewer',tenantId:1,branchId:1,membershipId:'1:viewer',actorType:'VENDOR',permissions:['POS_REFUND_VIEW'],availableActorTypes:['VENDOR']},error:null} as ReturnType<typeof useSession>);
 render(<CashRefunds {...props}/>);
 expect(screen.getByText('Recover paid refund')).toBeTruthy();
 expect(screen.queryByText('Calculate cash refund')).toBeNull();
 expect(screen.queryByText('Approve & record cash handover')).toBeNull();
});
it('does not expose paid-refund recovery without POS_REFUND_VIEW',()=>{
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{username:'cashier',tenantId:1,branchId:1,membershipId:'1:cashier',actorType:'VENDOR',permissions:['POS_REFUND_APPROVE','POS_REFUND_CASH_RECORD'],availableActorTypes:['VENDOR']},error:null} as ReturnType<typeof useSession>);
 render(<CashRefunds {...props}/>);
 expect(screen.getByText('Calculate cash refund')).toBeTruthy();
 expect(screen.queryByText('Recover paid refund')).toBeNull();
});

it('submits an explicitly confirmed mock original-tender refund with no cash handover',async()=>{
 const state=vi.mocked(useSession).getMockImplementation()!();
 vi.mocked(useSession).mockReturnValue({...state,account:{...state.account!,permissions:[...state.account!.permissions,'POS_TENDER_MANUAL_VERIFY']}});
 const simulated={...paid,method:'UPI',status:'MOCK_REFUNDED',reason:'Approved simulation'};
 vi.mocked(api).mockImplementation(async (_path,body)=>body?simulated:{...quote,drawerCash:0,message:'MOCK UPI original-tender refund. No funds move.'});
 render(<CashRefunds {...props}/>);
 fireEvent.change(screen.getByLabelText('Inspected return ID'),{target:{value:'return-1'}});
 fireEvent.click(screen.getByLabelText('Simulate refund to the original UPI or card tender'));
 fireEvent.click(screen.getByText('Calculate mock original-tender refund'));
 await screen.findByText('MOCK UPI original-tender refund. No funds move.');
 expect(api).toHaveBeenCalledWith('/refunds/quote/return-1?sessionId=shift-1&simulated=true');
 fireEvent.change(screen.getByLabelText('Cash refund reason'),{target:{value:'Approved simulation'}});
 expect((screen.getByText('Record mock original-tender refund') as HTMLButtonElement).disabled).toBe(true);
 fireEvent.click(screen.getByLabelText('I approve this simulation. No funds will move.'));
 fireEvent.click(screen.getByText('Record mock original-tender refund'));
 await waitFor(()=>expect(props.onRecorded).toHaveBeenCalledWith(simulated));
 expect(api).toHaveBeenCalledWith('/refunds',expect.objectContaining({confirmation:'SIMULATE_ORIGINAL_TENDER'}),expect.any(String));
});

it('estimates a replacement price difference without enabling refund submission in the preview',async()=>{
 const state=vi.mocked(useSession).getMockImplementation()!();
 vi.mocked(useSession).mockReturnValue({...state,account:{...state.account!,permissions:[...state.account!.permissions,'POS_SALE_CREATE']}});
 vi.mocked(api).mockImplementation(async path=>path.includes('replacementCode=')
  ?{replacementName:'Replacement panel',quantity:2,replacementTotal:132,returnValue:110,difference:22}:quote);
 render(<CashRefunds {...props}/>);
 await review();
 fireEvent.click(screen.getByText('Estimate a replacement exchange'));
 expect(screen.queryByText('Approve & record cash handover')).toBeNull();
 fireEvent.change(screen.getByLabelText('Replacement SKU or barcode'),{target:{value:'REPLACE'}});
 fireEvent.change(screen.getByLabelText('Replacement quantity'),{target:{value:'2'}});
 fireEvent.click(screen.getByText('Calculate exchange difference'));
 await screen.findByText('Estimated amount to collect');
 expect(screen.getByText('22.00')).toBeTruthy();
 expect(api).toHaveBeenLastCalledWith('/refunds/quote/return-1?sessionId=shift-1&simulated=false&replacementCode=REPLACE&replacementQuantity=2');
 expect(props.onRecorded).not.toHaveBeenCalled();
});

it('finds an in-stock replacement by name and settles the server-calculated mock price difference',async()=>{
 const state=vi.mocked(useSession).getMockImplementation()!();
 vi.mocked(useSession).mockReturnValue({...state,account:{...state.account!,permissions:[...state.account!.permissions,'POS_SALE_CREATE','POS_SALE_CANCEL','POS_RECEIPT_VIEW']}});
 const onExchangeReceipt=vi.fn();
 vi.mocked(api).mockImplementation(async (path,body)=>{
  if(path==='/refunds'){
   if((body as {confirmation:string}).confirmation==='SETTLE_EXCHANGE_MOCK')
    return {id:'replacement-hold',receipt_number:2,exchange_difference:-44,payment_mode:'MOCK'};
   return {id:'replacement-hold',status:'DRAFT',expiresAt:'2026-12-12T09:00:00Z'};
  }
  if(path.startsWith('/catalogue?'))return {items:[{id:3,name:'Replacement panel',sku:'REPLACE',quantity:4}]};
  if(path.includes('replacementCode='))return {replacementName:'Replacement panel',quantity:1,replacementTotal:66,returnValue:110,difference:-44,returnQuoteHash:quote.quoteHash};
  return quote;
 });
 render(<CashRefunds {...props} onExchangeReceipt={onExchangeReceipt}/>);
 await review();
 fireEvent.click(screen.getByText('Estimate a replacement exchange'));
 fireEvent.click(screen.getByText('Find replacement by name'));
 fireEvent.change(screen.getByLabelText('Replacement product name'),{target:{value:'Replacement panel'}});
 fireEvent.click(screen.getByText('Search replacement products'));
 fireEvent.click(await screen.findByRole('button',{name:'Select Replacement panel (REPLACE)'}));
 expect(api).toHaveBeenCalledWith('/catalogue?q=Replacement+panel&inStock=true&size=12');
 expect(screen.getByLabelText<HTMLInputElement>('Replacement SKU or barcode').value).toBe('REPLACE');
 fireEvent.click(screen.getByText('Calculate exchange difference'));
 await screen.findByText('Estimated amount to refund');
 expect(screen.getByText('44.00')).toBeTruthy();
 expect(api).toHaveBeenLastCalledWith('/refunds/quote/return-1?sessionId=shift-1&simulated=false&replacementCode=REPLACE&replacementQuantity=1');
 fireEvent.click(screen.getByRole('button',{name:'Reserve replacement stock'}));
 await screen.findByText(/Replacement reservation replacement-hold/);
 expect(api).toHaveBeenLastCalledWith('/refunds',expect.objectContaining({
  confirmation:'RESERVE_EXCHANGE',quoteHash:quote.quoteHash,exchangeReservation:{
   code:'REPLACE',quantity:1,simulated:false,replacementTotal:66,
  },
 }),expect.any(String));
 const settle=screen.getByRole<HTMLButtonElement>('button',{name:'Settle mock exchange and open receipt'});
 expect(settle.disabled).toBe(true);
 fireEvent.click(screen.getByLabelText('Confirm mock exchange adjustment. No funds will move.'));
 fireEvent.click(settle);
 await waitFor(()=>expect(onExchangeReceipt).toHaveBeenCalledWith(expect.objectContaining({receipt_number:2,exchange_difference:-44})));
 expect(api).toHaveBeenLastCalledWith('/refunds',expect.objectContaining({
  confirmation:'SETTLE_EXCHANGE_MOCK',exchangeSettlement:{replacementOrderId:'replacement-hold',difference:-44,originalTerminal:false},
 }),expect.any(String));
 expect(props.onRecorded).not.toHaveBeenCalled();
});
