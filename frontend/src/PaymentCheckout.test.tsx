import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import PaymentCheckout from './PaymentCheckout';
import {api} from './api';
import {marketplaceApi} from './marketplaceApi';
vi.mock('./api',()=>({api:vi.fn()}));vi.mock('./marketplaceApi',()=>({marketplaceApi:vi.fn()}));
afterEach(()=>{cleanup();vi.resetAllMocks();});
const payment={orderId:'order-1',attemptId:null,method:null,state:'NOT_STARTED',amount:110,orderTotal:110,
 merchantAccount:null,mockEnabled:true,paymentMode:'MOCK',paymentAvailable:true,checkoutUrl:null,message:'Local test simulation'};
it('keeps online payments unavailable when the selected adapter or verified account is unavailable',async()=>{
 vi.mocked(marketplaceApi).mockResolvedValue({...payment,mockEnabled:false,paymentMode:'LIVE',paymentAvailable:false,message:'Provider not configured'});
 render(<PaymentCheckout orderId="order-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 expect(marketplaceApi).not.toHaveBeenCalled();fireEvent.click(screen.getByText('Check payment options / status'));
 await screen.findByText('Provider not configured');expect(screen.queryByText('Start test UPI payment')).toBeNull();
});
it('keeps explicitly flagged online simulation separate from terminal verification',async()=>{
 const complete=vi.fn();
 vi.mocked(marketplaceApi).mockImplementation(async(path,_method,body)=>path.endsWith('/confirm')
  ?{...payment,state:'CONFIRMED',attemptId:'attempt-1',method:'UPI'}
  :body?{...payment,state:'PENDING',attemptId:'attempt-1',method:'UPI',merchantAccount:'mock-vendor-1'}:payment);
 render(<PaymentCheckout orderId="order-1" onComplete={complete} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Check payment options / status'));await screen.findByText('Start test UPI payment');
 fireEvent.click(screen.getByText('Start test UPI payment'));await screen.findByText('Resolve mock payment outcome');
 expect(complete).not.toHaveBeenCalled();fireEvent.click(screen.getByText('Resolve mock payment outcome'));
 await waitFor(()=>expect(complete).toHaveBeenCalledOnce());expect(api).not.toHaveBeenCalled();
});
it('offers a retry after a confirmed failure rather than leaving the order stuck',async()=>{
 const complete=vi.fn();let starts=0;
 vi.mocked(marketplaceApi).mockImplementation(async(_path,method,body)=>{
  if(method==='GET')return payment;
  const payload=body as {method?:string}|undefined;
  if(method==='POST'&&payload?.method){starts++;return {...payment,state:starts===1?'FAILED':'PENDING',attemptId:'attempt-'+starts,method:payload.method};}
  return {...payment,state:'CONFIRMED',attemptId:'attempt-2',method:'CARD'};
 });
 render(<PaymentCheckout orderId="order-1" onComplete={complete} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Check payment options / status'));await screen.findByText('Start test UPI payment');
 fireEvent.click(screen.getByText('Start test UPI payment'));await screen.findByText(/Payment was declined/);
 fireEvent.click(screen.getByText('Retry test card payment'));await screen.findByText('Resolve mock payment outcome');
 fireEvent.click(screen.getByText('Resolve mock payment outcome'));await waitFor(()=>expect(complete).toHaveBeenCalledOnce());
});
it('recovers status after uncertain initiation and never claims completion',async()=>{
 const complete=vi.fn();vi.mocked(marketplaceApi).mockImplementation(async(_path,method)=>{if(method==='POST')throw Error('Connection lost');return payment;});
 render(<PaymentCheckout orderId="order-1" onComplete={complete} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Check payment options / status'));await screen.findByText('Start test card payment');
 fireEvent.click(screen.getByText('Start test card payment'));await screen.findByRole('alert');
 expect(screen.queryByText('Start test card payment')).toBeNull();expect(complete).not.toHaveBeenCalled();
 fireEvent.click(screen.getByText('Check payment options / status'));await screen.findByText('Start test card payment');
});
it('renders a checkout URL returned by the server-side allowlisted live adapter',async()=>{
 vi.mocked(marketplaceApi).mockResolvedValue({...payment,state:'PENDING',paymentMode:'LIVE',mockEnabled:false,
  attemptId:'live-attempt',paymentAvailable:true,checkoutUrl:'https://payments.example.test/session/abc'});
 render(<PaymentCheckout orderId="order-1" onComplete={vi.fn()} onBusyChange={vi.fn()}/>);
 fireEvent.click(screen.getByText('Check payment options / status'));
 const link=await screen.findByRole('link',{name:'Continue to secure payment provider'});
 expect(link.getAttribute('href')).toBe('https://payments.example.test/session/abc');
 expect(link.getAttribute('rel')).toBe('noopener noreferrer');
});
