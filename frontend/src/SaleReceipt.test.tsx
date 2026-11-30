import {cleanup,fireEvent,render,screen,within} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import SaleReceipt from './SaleReceipt';
import type {Receipt} from './types';
afterEach(cleanup);
it('prints the saved physical terminal method and result reference',()=>{render(<SaleReceipt receipt={{...receipt,payment_method:'CARD',payment_reference:'terminal-result-123',cash_received:0,change_given:0}}/>);expect(screen.getByText('Walk-in · CARD')).toBeTruthy();expect(screen.getByText('Terminal payment reference: terminal-result-123')).toBeTruthy();expect(screen.queryByText(/no funds collected/)).toBeNull();});
it('clearly labels mock card payments as mock transactions',()=>{render(<SaleReceipt receipt={{...receipt,payment_method:'CARD',payment_mode:'MOCK',cash_received:0,change_given:0}}/>);expect(screen.getByText('Walk-in · MOCK CARD (no funds collected)')).toBeTruthy();});
const receipt:Receipt={id:'order',branch_id:1,receipt_number:9,total:99,cash_received:100,change_given:1,tax_invoice:false,receipt_seller_name:'Saved seller',receipt_outlet_name:'Saved outlet',issued_at:'2026-11-13T12:00:00Z',items:[{name:'Solar panel',quantity:1,price:90,list_price:100,discount:10,tax:9,tax_rate:10,total:99}],invoices:[]};
it('renders saved identity, itemized tax/discount amounts and cash change',()=>{render(<SaleReceipt receipt={receipt}/>);expect(screen.getByText('Saved seller')).toBeTruthy();expect(screen.getByText('Saved outlet')).toBeTruthy();expect(screen.getByRole('heading',{name:'Receipt 1/9'})).toBeTruthy();const row=screen.getByRole('row',{name:/Solar panel/});expect(within(row).getByText('10.00')).toBeTruthy();expect(within(row).getByText('99.00')).toBeTruthy();expect(screen.getByText('Change given')).toBeTruthy();expect(screen.getByText('1.00')).toBeTruthy();expect(screen.getByText(/No tax invoice is linked/)).toBeTruthy();});
it('uses immutable invoice identity for a legacy receipt and preserves the copy number',()=>{render(<SaleReceipt receipt={{...receipt,receipt_seller_name:null,receipt_outlet_name:null,copy:true,invoices:[{invoice_number:'INV-1-9',seller_name:'Invoice seller',outlet_name:'Invoice outlet'}]}}/>);expect(screen.getByRole('heading',{name:'COPY · Receipt 1/9'})).toBeTruthy();expect(screen.getByText('Invoice seller')).toBeTruthy();expect(screen.getByText(/Tax invoice INV-1-9/)).toBeTruthy();expect(screen.queryByText(/Historical seller\/outlet identity is incomplete/)).toBeNull();});
it('marks missing legacy identity, issue time and discounts rather than substituting current data',()=>{render(<SaleReceipt receipt={{...receipt,receipt_seller_name:undefined,receipt_outlet_name:undefined,issued_at:null,items:[{...receipt.items[0],discount:undefined}]}}/>);expect(screen.getByText('Seller name not recorded')).toBeTruthy();expect(screen.getByText('Outlet name not recorded')).toBeTruthy();expect(screen.getByText('Issue time not recorded')).toBeTruthy();expect(screen.getByText('Not recorded')).toBeTruthy();});
it('retains parent-owned audited print actions and displays errors separately from saved facts',()=>{const click=vi.fn();render(<SaleReceipt receipt={receipt} error="Copy denied"><button onClick={click}>Print audited copy</button></SaleReceipt>);fireEvent.click(screen.getByText('Print audited copy'));expect(click).toHaveBeenCalledOnce();expect(screen.getByRole('alert').textContent).toBe('Copy denied');expect(receipt.copy).toBeUndefined();expect(screen.getByText('Saved seller')).toBeTruthy();});
it('rejects an invalid issue timestamp without changing receipt facts',()=>{render(<SaleReceipt receipt={{...receipt,issued_at:'invalid'}}/>);expect(screen.getByText('Issue time not recorded')).toBeTruthy();expect(screen.getByRole('row',{name:/Solar panel/})).toBeTruthy();});

it('shows per-tender order total, amount applied, cash change and collection attribution',()=>{
 render(<SaleReceipt receipt={{...receipt,cash_received:150,change_given:25,tenders:[{
  method:'CASH',appliedAmount:125,orderTotal:500,cashReceived:150,changeGiven:25,
  paymentMode:'CASH',collectedBy:'cashier.one',collectedAt:'2026-11-30T10:00:00Z'
 }]}}/>);
 expect(screen.getByText(/Applied 125.00 of order total 500.00/)).toBeTruthy();
 expect(screen.getByText(/Cash received 150.00 · Change 25.00/)).toBeTruthy();
 expect(screen.getByText(/Collected by cashier.one/)).toBeTruthy();
});
