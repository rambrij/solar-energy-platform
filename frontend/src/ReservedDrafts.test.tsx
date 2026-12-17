import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import {useSession} from './session';
import ReservedDrafts from './ReservedDrafts';
import { api, ApiError } from './api';
import { marketplaceApi } from './marketplaceApi';
vi.mock('./api', async original => ({ ...await original<typeof import('./api')>(), api: vi.fn() }));
vi.mock('./marketplaceApi', async original => ({ ...await original<typeof import('./marketplaceApi')>(), marketplaceApi: vi.fn() }));
vi.mock('./session',()=>({useSession:vi.fn()}));
const vendorSession={status:'authenticated',loading:false,refreshing:false,account:{username:'cashier',tenantId:1,branchId:10,membershipId:'1:cashier',actorType:'VENDOR',permissions:['POS_VIEW','POS_SALE_CREATE','POS_SALE_CANCEL','POS_TENDER_CASH_RECORD','POS_TENDER_EXTERNAL_RECORD','POS_RECEIPT_VIEW'],availableActorTypes:['VENDOR']},error:null};
beforeEach(()=>{vi.mocked(useSession).mockReturnValue(vendorSession as ReturnType<typeof useSession>);});
const draft = { id: 'd1', vendorName: 'Vendor A', channel: 'IN_STORE', sessionId:'s1', status: 'DRAFT', total: 110, expiresAt: '2030-01-01T00:00:00Z', message: 'Unpaid reservation', items: [{ productId: 1, name: 'Panel', quantity: 1, unitPrice: 100, tax: 10, total: 110 }] };
afterEach(() => { cleanup(); vi.resetAllMocks(); sessionStorage.clear(); });
it('loads customer orders before reserving the cart and shows payment after reservation', async () => {
  const online={...draft,channel:'ONLINE'};
  let reserved=false;
  vi.mocked(marketplaceApi).mockImplementation(async(path,method)=>{
    if(path.endsWith('/payment'))return {orderId:online.id,state:'NOT_STARTED',paymentAvailable:false};
    if(method==='POST'){reserved=true;return online;}
    return reserved?[online]:[];
  });
  render(<ReservedDrafts mode="online" cartId="cart-1"/>);
  fireEvent.click(await screen.findByRole('button',{name:'Continue to payment'}));
  await screen.findByRole('heading',{name:'Payment'});
  expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/checkout/drafts','POST',{expectedCartId:'cart-1'},expect.any(String));
  expect(screen.queryByText('Complete reserved cash sale')).toBeNull();
});
it('persists the original create request and key across reloads and edited selections', async () => {
  vi.mocked(api).mockImplementation(async (_path, body) => { if (body) throw new Error('Lost response'); return []; });
  const onBlocked = vi.fn();
  const view = render(<ReservedDrafts mode="pos" session="s1" items={[{ productId: 1, quantity: 1 }]} onBlocked={onBlocked} />);
  fireEvent.click(screen.getByText('Reserve walk-in sale without payment')); await screen.findByText(/Draft outcome is uncertain/);
  view.unmount(); render(<ReservedDrafts mode="pos" session="s1" items={[{ productId: 2, quantity: 3 }]} onBlocked={onBlocked} />);
  fireEvent.click(screen.getByText('Retry same draft operation'));
  await waitFor(() => expect(vi.mocked(api).mock.calls.filter(call => call[1])).toHaveLength(2));
  const calls = vi.mocked(api).mock.calls.filter(call => call[1]); expect(calls[0]).toEqual(calls[1]); expect(onBlocked).toHaveBeenCalledWith(true);
});
it('explains the configured buyer requirements and keeps the rejected form available', async () => {
  const message = 'Buyer name and address are required by this outlet';
  vi.mocked(api).mockImplementation(async (_path, body) => {
    if (body) throw new ApiError(409, 'BUYER_DETAILS_REQUIRED', message);
    return [];
  });
  const onDraftCreated = vi.fn();
  render(<ReservedDrafts mode="pos" session="s1" items={[{ productId: 1, quantity: 1 }]}
    invoiceRequested buyer={{ name: 'Guest' }} onDraftCreated={onDraftCreated} />);
  fireEvent.click(screen.getByRole('button', { name: 'Reserve walk-in sale without payment' }));
  await screen.findByText(message);
  expect(onDraftCreated).not.toHaveBeenCalled();
  expect(sessionStorage.getItem('pos-reserved-attempt-v1:s1')).toBeNull();
});
it('finalizes cash into a receipt and keeps receipt recovery separate from a new sale', async () => {
  let paid = false;
  let responses = 0;
  const receipt = { id: 'd1', branch_id: 10, receipt_number: 2, items: [], invoices: [], total: 110, cash_received: 120, change_given: 10 };
  vi.mocked(api).mockImplementation(async path => {
    if (path.endsWith('/finalize-cash')) {
      paid = true;
      return ++responses === 1 ? { ...receipt, id: 'another-sale' } : receipt;
    }
    if (path.startsWith('/receipts/')) return receipt;
    return [{ ...draft, status: paid ? 'PAID' : 'DRAFT' }];
  });
  const onReceipt = vi.fn(); render(<ReservedDrafts mode="pos" session="s1" onReceipt={onReceipt} />);
  await screen.findByText('Vendor A · DRAFT'); fireEvent.change(screen.getByLabelText('Cash received for reserved sale'), { target: { value: '120' } });
  fireEvent.click(screen.getByText('Complete reserved cash sale'));
  fireEvent.click(await screen.findByText('Retry same draft operation'));
  await screen.findByText('Recover sale receipt');
  const attempts = vi.mocked(api).mock.calls.filter(([path]) => path.endsWith('/finalize-cash'));
  expect(attempts).toHaveLength(2);
  expect(attempts[0]).toEqual(attempts[1]);
  expect(onReceipt).toHaveBeenCalledWith(receipt, true);
  fireEvent.click(screen.getByText('Recover sale receipt')); await waitFor(() => expect(onReceipt).toHaveBeenLastCalledWith(receipt, false));
});
it('requires a cancellation reason and reloads released stock state', async () => {
  let cancelled = false;
  vi.mocked(api).mockImplementation(async (_path, body) => { if (body) { cancelled = true; return { ...draft, status: 'CANCELLED' }; } return [{ ...draft, status: cancelled ? 'CANCELLED' : 'DRAFT' }]; });
  render(<ReservedDrafts mode="pos" session="s1" />); await screen.findByText('Cancel draft d1');
  expect((screen.getByText('Cancel draft d1') as HTMLButtonElement).disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('Cancellation reason'), { target: { value: 'Customer changed mind' } });fireEvent.click(screen.getByText('Cancel draft d1'));
  await screen.findByText('Vendor A · CANCELLED');expect(api).toHaveBeenCalledWith('/drafts/d1/cancel', { reason: 'Customer changed mind' }, undefined);
});
it('retains an uncertain cash finalization and retries the same order and received amount', async () => {
  const attempt = { action: 'cash', id: 'd1', body: { cashReceived: '120' } };
  sessionStorage.setItem('pos-reserved-attempt-v1:s1', JSON.stringify(attempt));
  const receipt = { id: 'd1', branch_id: 10, receipt_number: 2, items: [], invoices: [] };vi.mocked(api).mockImplementation(async (path, body) => body ? receipt : [{ ...draft, status: 'PAID' }]);
  const onReceipt = vi.fn();render(<ReservedDrafts mode="pos" session="s1" disabled onReceipt={onReceipt} />);
  fireEvent.click(screen.getByText('Retry same draft operation'));await waitFor(() => expect(onReceipt).toHaveBeenCalledWith(receipt, true));
  expect(api).toHaveBeenCalledWith('/drafts/d1/finalize-cash', { cashReceived: '120' }, undefined);
  expect(sessionStorage.getItem('pos-reserved-attempt-v1:s1')).toBeNull();
});
it('allows explicit local reconciliation when the server confirms an expired unpaid draft', async () => {
  sessionStorage.setItem('pos-reserved-attempt-v1:s1',JSON.stringify({action:'cash',id:'d1',body:{cashReceived:'120'}}));
  vi.mocked(api).mockResolvedValue([{...draft,status:'EXPIRED'}]);
  render(<ReservedDrafts mode="pos" session="s1" />); await screen.findByText('Acknowledge resolved draft status');
  fireEvent.click(screen.getByText('Acknowledge resolved draft status')); expect(sessionStorage.getItem('pos-reserved-attempt-v1:s1')).toBeNull();
});

it('recovers an older draft beyond the recent list and retains it during reload',async()=>{
 vi.mocked(api).mockImplementation(async path=>path==='/drafts/old-draft'?{...draft,id:'old-draft',sessionId:'s1'}:[]);render(<ReservedDrafts mode="pos" session="s1"/>);fireEvent.change(screen.getByLabelText('Reservation reference'),{target:{value:'old-draft'}});fireEvent.click(screen.getByText('Recover reservation by reference'));await screen.findByLabelText('Draft old-draft');fireEvent.click(screen.getByText('Reload reserved drafts'));await waitFor(()=>expect(api).toHaveBeenCalledTimes(4));expect(screen.getByLabelText('Draft old-draft')).toBeTruthy();
});
it('blocks expired and other-session recovered cash sales without inventing cancellation',async()=>{
 vi.mocked(api).mockImplementation(async path=>path==='/drafts/old-draft'?{...draft,id:'old-draft',sessionId:'older-session',expired:true}:[]);render(<ReservedDrafts mode="pos" session="s1"/>);fireEvent.change(screen.getByLabelText('Reservation reference'),{target:{value:'old-draft'}});fireEvent.click(screen.getByText('Recover reservation by reference'));await screen.findByLabelText('Draft old-draft');fireEvent.change(screen.getByLabelText('Cash received for reserved sale'),{target:{value:'120'}});expect((screen.getByText('Complete reserved cash sale') as HTMLButtonElement).disabled).toBe(true);expect(screen.getByText(/Reserved under another cashier session/)).toBeTruthy();expect(screen.getByText(/Reservation time elapsed/)).toBeTruthy();expect(vi.mocked(api).mock.calls.every(call=>call[1]===undefined)).toBe(true);
});
it('keeps an uncertain cash command locked when a reference lookup finds PAID',async()=>{
 const attempt={action:'cash',id:'old-draft',body:{cashReceived:'120'}};sessionStorage.setItem('pos-reserved-attempt-v1:s1',JSON.stringify(attempt));vi.mocked(api).mockImplementation(async path=>path==='/drafts/old-draft'?{...draft,id:'old-draft',status:'PAID'}:[]);const onBlocked=vi.fn();render(<ReservedDrafts mode="pos" session="s1" onBlocked={onBlocked}/>);fireEvent.click(screen.getByText('Recover reservation by reference'));await screen.findByText('Vendor A · PAID');expect(sessionStorage.getItem('pos-reserved-attempt-v1:s1')).not.toBeNull();expect(onBlocked).toHaveBeenLastCalledWith(true);expect(screen.getByText('Retry same draft operation')).toBeTruthy();expect(screen.queryByText('Acknowledge resolved draft status')).toBeNull();
});

it('retains the known hold and blocks new commands after status refresh fails',async()=>{
 let denied=false;vi.mocked(api).mockImplementation(async path=>{if(denied)throw new Error('Offline');return path==='/drafts/d1'?draft:[draft];});const onBlocked=vi.fn();render(<ReservedDrafts mode="pos" session="s1" onBlocked={onBlocked}/>);await screen.findByLabelText('Draft d1');fireEvent.change(screen.getByLabelText('Cancellation reason'),{target:{value:'Buyer cancelled'}});denied=true;fireEvent.click(screen.getByText('Reload reserved drafts'));await screen.findByText(/Displayed records are last known/);expect(screen.getByLabelText('Draft d1')).toBeTruthy();expect((screen.getByText('Cancel draft d1') as HTMLButtonElement).disabled).toBe(true);expect(onBlocked).toHaveBeenLastCalledWith(true);
});

it('keeps cash and cancellation reason attached to each reservation instead of shared inputs',async()=>{
 vi.mocked(api).mockResolvedValue([draft,{...draft,id:'d2',total:220}]);render(<ReservedDrafts mode="pos" session="s1"/>);const first=await screen.findByLabelText('Draft d1'),second=screen.getByLabelText('Draft d2');fireEvent.change(within(first).getByLabelText('Cash received for reserved sale'),{target:{value:'110'}});fireEvent.change(within(first).getByLabelText('Cancellation reason'),{target:{value:'First only'}});expect((within(first).getByText('Complete reserved cash sale') as HTMLButtonElement).disabled).toBe(false);expect((within(second).getByText('Complete reserved cash sale') as HTMLButtonElement).disabled).toBe(true);expect((within(second).getByLabelText('Cancellation reason') as HTMLInputElement).value).toBe('');const descriptions=screen.getAllByLabelText('Cash received for reserved sale').map(input=>input.getAttribute('aria-describedby'));expect(new Set(descriptions).size).toBe(2);
});
it('offers exact cash for the selected reservation and blocks a short amount',async()=>{
 vi.mocked(api).mockResolvedValue([draft]);render(<ReservedDrafts mode="pos" session="s1"/>);await screen.findByLabelText('Draft d1');fireEvent.change(screen.getByLabelText('Cash received for reserved sale'),{target:{value:'109.99'}});expect((screen.getByText('Complete reserved cash sale') as HTMLButtonElement).disabled).toBe(true);fireEvent.click(screen.getByRole('button',{name:/Exact amount/}));expect((screen.getByLabelText('Cash received for reserved sale') as HTMLInputElement).value).toBe('110.00');expect((screen.getByText('Complete reserved cash sale') as HTMLButtonElement).disabled).toBe(false);expect(vi.mocked(api).mock.calls.every(call=>call[1]===undefined)).toBe(true);
});

it('shows held and completed bills in tabs with counts, a hold timer and arrow-key navigation', async () => {
  const paid = { ...draft, id: 'd2', status: 'PAID' };
  vi.mocked(api).mockImplementation(async () => [draft, paid]);
  render(<ReservedDrafts mode="pos" session="s1" />); await screen.findByText('Vendor A · DRAFT');
  const tabs = screen.getByRole('tablist', { name: 'Held and completed bills' });
  expect(within(tabs).getByRole('tab', { name: /^All 2/ }).getAttribute('aria-selected')).toBe('true');
  expect(within(tabs).getByRole('tab', { name: /^Held bills 1/ })).toBeTruthy(); expect(within(tabs).getByRole('tab', { name: /^Completed 1/ })).toBeTruthy();
  expect(screen.getByRole('timer').textContent).toMatch(/Time left on hold: \d+d \d+h/);
  fireEvent.click(within(tabs).getByRole('tab', { name: /^Held bills/ }));
  expect(screen.getByText('Vendor A · DRAFT')).toBeTruthy(); expect(screen.queryByText('Vendor A · PAID')).toBeNull();
  fireEvent.keyDown(within(tabs).getByRole('tab', { name: /^Held bills/ }), { key: 'ArrowRight' });
  expect(within(tabs).getByRole('tab', { name: /^Completed/ }).getAttribute('aria-selected')).toBe('true');
  expect(screen.getByText('Vendor A · PAID')).toBeTruthy(); expect(screen.queryByText('Vendor A · DRAFT')).toBeNull();
  expect(screen.getByRole('tabpanel').getAttribute('aria-labelledby')).toBe('held-tab-done');
});
it('explains an empty Held bills tab and offers no tabs for online drafts', async () => {
  vi.mocked(api).mockImplementation(async () => [{ ...draft, status: 'PAID' }]);
  const view = render(<ReservedDrafts mode="pos" session="s1" />); await screen.findByText('Vendor A · PAID');
  fireEvent.click(screen.getByRole('tab', { name: /^Held bills/ })); expect(screen.getByRole('status').textContent).toContain('No bills are on hold');
  view.unmount(); vi.mocked(marketplaceApi).mockImplementation(async () => [{ ...draft, channel: 'ONLINE' }]);
  render(<ReservedDrafts mode="online" cartId="c" />); await screen.findByRole('heading',{name:'Order summary'});
  expect(screen.queryByRole('tablist')).toBeNull();
});


it('hides POS draft mutations and online payment fallback without tender grants',async()=>{
 vi.mocked(useSession).mockReturnValue({status:'authenticated',loading:false,refreshing:false,account:{...vendorSession.account,permissions:['POS_VIEW']},error:null} as ReturnType<typeof useSession>);
 vi.mocked(api).mockResolvedValue([draft]);
 render(<ReservedDrafts mode="pos" session="s1" items={[{productId:1,quantity:1}]}/>);
 await screen.findByText('Vendor A · DRAFT');
 expect(screen.queryByText('Reserve walk-in sale without payment')).toBeNull();
 expect(screen.queryByText('Cancel draft d1')).toBeNull();
 expect(screen.queryByText('Complete reserved cash sale')).toBeNull();
 expect(screen.queryByLabelText('Cash received for reserved sale')).toBeNull();
 expect(screen.queryByText('Tender method')).toBeNull();
 expect(screen.queryByText('Continue to payment')).toBeNull();
});


it('submits the online delivery address without persisting it in retry storage', async () => {
 vi.mocked(marketplaceApi).mockImplementation(async(_path,method)=>{if(method==='POST')throw Error('Connection lost');return [];});
 const view=render(<ReservedDrafts mode="online" cartId="cart-1"/>);
 const address='18 Example Lane, Pune 411001';
 fireEvent.change(await screen.findByLabelText('Delivery address'),{target:{value:address}});
 fireEvent.click(screen.getByRole('button',{name:'Continue to payment'}));
 await screen.findByText(/The order status is uncertain/);
 expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/customer/checkout/drafts','POST',
  {expectedCartId:'cart-1',deliveryAddress:address},expect.any(String));
 const saved=sessionStorage.getItem('online-reserved-attempt-v1')!;
 expect(saved).not.toContain(address);
 view.unmount();
 render(<ReservedDrafts mode="online" cartId="cart-1"/>);
 fireEvent.click(screen.getByText('Retry same draft operation'));
 expect((await screen.findByRole('alert')).textContent).toContain('Re-enter the original delivery address');
 expect(vi.mocked(marketplaceApi).mock.calls.filter(([,method])=>method==='POST')).toHaveLength(1);
 fireEvent.change(screen.getByLabelText(/Delivery address/),{target:{value:address}});
 fireEvent.click(screen.getByText('Retry same draft operation'));
 await waitFor(()=>expect(marketplaceApi).toHaveBeenLastCalledWith('/api/v1/customer/checkout/drafts','POST',
  {expectedCartId:'cart-1',deliveryAddress:address},JSON.parse(saved).key));
});
