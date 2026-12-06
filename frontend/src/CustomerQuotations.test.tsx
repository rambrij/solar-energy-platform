import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import CustomerQuotations from './CustomerQuotations';
const {apiMock,downloadMock}=vi.hoisted(()=>({apiMock:vi.fn(),downloadMock:vi.fn()}));
vi.mock('./marketplaceApi',()=>({marketplaceApi:apiMock,downloadProtectedPdf:downloadMock}));
const quote={id:12,enquiryId:8,status:'OPEN',acceptedRevisionNumber:null,convertedOrderId:null,version:0,revisions:[{id:19,revisionNumber:1,status:'SENT',currency:'INR',validUntil:'2099-01-01T00:00:00Z',subtotal:10000,taxTotal:1800,total:11800,terms:'Roof inspection before installation',sentAt:'2026-11-27T10:00:00Z',items:[{productId:3,name:'Solar inverter',quantity:1,listPrice:10000,unitPrice:10000,discountPercent:0,taxRate:18,tax:1800,total:11800}]}]};
beforeEach(()=>{apiMock.mockImplementation((path:string,method='GET',body?:unknown)=>path==='/api/v1/customer/quotations'?Promise.resolve([quote]):Promise.resolve({quotation:{...quote,status:(body as {accept:boolean}).accept?'CONVERTED':'OPEN',acceptedRevisionNumber:1,convertedOrderId:(body as {accept:boolean}).accept?'order-12':null},order:(body as {accept:boolean}).accept?{id:'order-12',status:'DRAFT',total:11800,expiresAt:'2099-01-01T00:00:00Z',items:[]}:null}));});
afterEach(()=>{cleanup();vi.clearAllMocks();});
it('shows the saved revision price, tax and validity to the global customer',async()=>{
 render(<CustomerQuotations/>);
 expect(await screen.findByText(/INR 11800\.00 · Valid until/)).toBeTruthy();
 expect(screen.getByText(/Roof inspection before installation/)).toBeTruthy();
});
it('accepts a current revision with a delivery address and displays the unpaid order',async()=>{
 render(<CustomerQuotations/>);
 const address=await screen.findByLabelText('Delivery address');
 fireEvent.change(address,{target:{value:'12 Solar Park\n411001'}});
 fireEvent.click(screen.getByRole('button',{name:'Accept quotation'}));
 await waitFor(()=>expect(apiMock).toHaveBeenCalledWith(
  '/api/v1/customer/quotations/12/revisions/1/decision','POST',{accept:true,reason:null,deliveryAddress:'12 Solar Park\n411001'}
 ));
 expect(await screen.findByText(/Order reservation created: order-12/)).toBeTruthy();
 expect(screen.getByText(/no payment has been taken/i)).toBeTruthy();
});
it('requires a rejection reason and posts a rejection decision',async()=>{
 render(<CustomerQuotations/>);
 const reject=await screen.findByRole('button',{name:'Reject quotation'});
 expect((reject as HTMLButtonElement).disabled).toBe(true);
 fireEvent.change(screen.getByLabelText('Reason (required to reject)'),{target:{value:'Please revise the installation scope'}});
 fireEvent.click(reject);
 await waitFor(()=>expect(apiMock).toHaveBeenCalledWith(
  '/api/v1/customer/quotations/12/revisions/1/decision','POST',
  {accept:false,reason:'Please revise the installation scope'}
 ));
 expect(await screen.findByText('Quotation revision rejected.')).toBeTruthy();
});

it('downloads only the authenticated customer quotation revision document',async()=>{
 render(<CustomerQuotations/>);
 fireEvent.click(await screen.findByRole('button',{name:'Download PDF'}));
 await waitFor(()=>expect(downloadMock).toHaveBeenCalledWith(
  '/api/v1/customer/quotations/12/revisions/1/document',
  'quotation-12-revision-1.pdf'
 ));
});


it('offers the existing checkout recovery route for a previously converted quotation',async()=>{
 apiMock.mockResolvedValueOnce([{...quote,status:'CONVERTED',acceptedRevisionNumber:1,convertedOrderId:'order-12'}]);
 render(<CustomerQuotations/>);
 const checkout=await screen.findByRole('link',{name:'Open checkout to recover this reservation'});
 expect(checkout.getAttribute('href')).toBe('/customer/reserved-cart?reservation=order-12');
 expect(screen.getByText('order-12',{selector:'strong'})).toBeTruthy();
 expect(screen.queryByRole('button',{name:'Accept quotation'})).toBeNull();
});
