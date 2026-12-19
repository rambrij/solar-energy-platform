import {cleanup,fireEvent,render,screen} from '@testing-library/react';
import {afterEach,describe,expect,it,vi} from 'vitest';
import {api} from './api';
import GuestReceiptAccess,{IssueGuestReceiptCode} from './GuestReceiptAccess';
import {marketplaceApi} from './marketplaceApi';

vi.mock('./api',()=>({api:vi.fn()}));
vi.mock('./marketplaceApi',()=>({marketplaceApi:vi.fn()}));

afterEach(cleanup);

describe('guest receipt access',()=>{
  it('shows a code after the cashier explicitly issues it',async()=>{
    const code='B'.repeat(43);
    vi.mocked(api).mockResolvedValueOnce({code});
    render(<IssueGuestReceiptCode orderId="order-1"/>);
    expect(screen.queryByLabelText('Guest receipt code')).toBeNull();
    fireEvent.click(screen.getByRole('button',{name:'Issue guest receipt code'}));
    expect(await screen.findByLabelText<HTMLInputElement>('Guest receipt code')).toHaveProperty('value',code);
    expect(api).toHaveBeenCalledWith('/receipts/order-1/guest-code',{});
  });

  it('submits proof in the request body and clears it after submission',async()=>{
    const code='C'.repeat(43);
    vi.mocked(marketplaceApi).mockResolvedValueOnce({
      id:'order-1',branch_id:1,receipt_number:9,total:110,cash_received:120,
      change_given:10,invoices:[],items:[],
    });
    render(<GuestReceiptAccess/>);
    const input=screen.getByLabelText<HTMLInputElement>('Guest receipt code');
    fireEvent.change(input,{target:{value:code}});
    fireEvent.click(screen.getByRole('button',{name:'View receipt'}));
    expect(await screen.findByRole('heading',{name:'Receipt 1/9'})).toBeTruthy();
    expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/guest-receipts/access','POST',{code});
    expect(input.value).toBe('');
  });
});
