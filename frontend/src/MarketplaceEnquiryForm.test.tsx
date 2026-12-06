import {cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {afterEach,expect,it,vi} from 'vitest';
import MarketplaceEnquiryForm from './MarketplaceEnquiryForm';
import {marketplaceApi} from './marketplaceApi';
const {sessionMock}=vi.hoisted(()=>({sessionMock:vi.fn()}));
vi.mock('./marketplaceApi',()=>({marketplaceApi:vi.fn()}));
vi.mock('./session',()=>({useSession:sessionMock}));
afterEach(()=>{cleanup();vi.clearAllMocks();});
it('requires explicit consent and sends a product enquiry to the selected vendor',async()=>{
 sessionMock.mockReturnValue({account:null});
 vi.mocked(marketplaceApi).mockResolvedValue({id:44,status:'NEW'});
 render(<MarketplaceEnquiryForm slug="vendor-a" collapsed item={{kind:'product',id:7,name:'Solar panel'}}/>);
 fireEvent.click(screen.getByText('Send a product enquiry'));
 fireEvent.change(screen.getByLabelText('Your name'),{target:{value:'A Customer'}});
 fireEvent.change(screen.getByLabelText('Email address'),{target:{value:'customer@example.test'}});
 fireEvent.change(screen.getByLabelText('Your question'),{target:{value:'Please share installation details'}});
 const submit=screen.getByText('Send enquiry') as HTMLButtonElement;
 expect(submit.disabled).toBe(true);
 fireEvent.click(screen.getByLabelText(/I agree to share my contact details/));
 expect(submit.disabled).toBe(false);
 fireEvent.click(submit);
 await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-a/enquiries','POST',{
  contactName:'A Customer',contactEmail:'customer@example.test',contactPhone:'',message:'Please share installation details',requestType:'GENERAL_ENQUIRY',productId:7,packageId:undefined,consent:true,linkToAccount:false
 }));
 expect(await screen.findByText('Your enquiry has been sent to this vendor. Reference #44.')).toBeTruthy();
});
it('uses the signed-in email for a linked product enquiry and preserves a separate contact email for unlinked enquiries',async()=>{
 sessionMock.mockReturnValue({account:{actorType:'CUSTOMER',username:'account@example.test'}});
 vi.mocked(marketplaceApi).mockResolvedValue({id:46,status:'NEW'});
 render(<MarketplaceEnquiryForm slug="vendor-a" collapsed item={{kind:'product',id:7,name:'Solar panel'}}/>);
 fireEvent.click(screen.getByText('Send a product enquiry'));
 const email=screen.getByLabelText('Email address') as HTMLInputElement;
 const link=screen.getByLabelText(/Link this enquiry to my customer account/);
 expect(email.value).toBe('account@example.test');
 fireEvent.change(email,{target:{value:'contact@example.test'}});
 fireEvent.click(link);
 expect(email.value).toBe('account@example.test');
 expect(email.readOnly).toBe(true);
 fireEvent.click(link);
 expect(email.value).toBe('contact@example.test');
 expect(email.readOnly).toBe(false);
 fireEvent.click(link);
 fireEvent.change(screen.getByLabelText('Your name'),{target:{value:'A Customer'}});
 fireEvent.change(screen.getByLabelText('Your question'),{target:{value:'Please share installation details'}});
 fireEvent.click(screen.getByLabelText(/I agree to share my contact details/));
 fireEvent.click(screen.getByText('Send enquiry'));
 await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-a/enquiries','POST',
  expect.objectContaining({contactEmail:'account@example.test',productId:7,linkToAccount:true})));
 expect((await screen.findByRole('status')).textContent).toContain('Reference #46.');
});

it('includes the selected solar package SKU in the vendor enquiry message',async()=>{
 sessionMock.mockReturnValue({account:null});
 vi.mocked(marketplaceApi).mockResolvedValue({id:45,status:'NEW'});
 render(<MarketplaceEnquiryForm slug="vendor-a" item={{kind:'package',id:8,name:'Solar package',sku:'SOL-WAAREE-3KW-ON'}}/>);
 expect(screen.getByText('SOL-WAAREE-3KW-ON')).toBeTruthy();
 fireEvent.change(screen.getByLabelText('Your name'),{target:{value:'A Customer'}});
 fireEvent.change(screen.getByLabelText('Email address'),{target:{value:'customer@example.test'}});
 fireEvent.change(screen.getByLabelText('Your question'),{target:{value:'Please send the exact equipment datasheets'}});
 fireEvent.click(screen.getByLabelText(/I agree to share my contact details/));
 fireEvent.click(screen.getByText('Send enquiry'));
 await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-a/enquiries','POST',expect.objectContaining({
  message:'Please send the exact equipment datasheets',requestType:'QUOTATION',
  productId:undefined,packageId:8,consent:true
 })));
});


it('shows follow-up guidance for the selected request type',()=>{
 sessionMock.mockReturnValue({account:null});
 render(<MarketplaceEnquiryForm slug="vendor-a"/>);
 const request=screen.getByLabelText('What do you need?');
 expect(screen.getByText(/may ask for more details before sending an offer/)).toBeTruthy();
 fireEvent.change(request,{target:{value:'Request a Site Survey'}});
 expect(screen.getByText(/does not book an appointment/)).toBeTruthy();
 fireEvent.change(request,{target:{value:'General Enquiry'}});
 expect(screen.getByText(/can reply using the contact details/)).toBeTruthy();
 expect(screen.queryByText(/arrange a survey/)).toBeNull();
});


const requestKinds = [
 ['Get a Quotation','QUOTATION'],['Request a Site Survey','SITE_SURVEY'],['General Enquiry','GENERAL_ENQUIRY'],
] as const;
const entryItems = [
 undefined,{kind:'product',id:7,name:'Panel',sku:'P7',overview:'Mono panels'},
 {kind:'package',id:8,name:'Package',sku:'PK8',overview:'3 kW on-grid system'},
] as const;

it.each(entryItems.flatMap(item=>requestKinds.map(([label,requestType])=>({item,label,requestType}))))(
 'sends $requestType through the same endpoint regardless of item context',async({item,label,requestType})=>{
  sessionMock.mockReturnValue({account:null});
  vi.mocked(marketplaceApi).mockResolvedValue({id:47,status:'NEW'});
  render(<MarketplaceEnquiryForm slug="vendor-a" vendorName="Selected seller" item={item} collapsed={item?.kind==='product'}/>);
  if(item?.kind==='product')fireEvent.click(screen.getByRole('button',{name:'Send a product enquiry'}));
  expect(screen.getByText('Vendor: Selected seller')).toBeTruthy();
  if(item)expect(screen.getByText(item.overview)).toBeTruthy();
  fireEvent.change(screen.getByLabelText('What do you need?'),{target:{value:label}});
  fireEvent.change(screen.getByLabelText('Your name'),{target:{value:'Buyer'}});
  fireEvent.change(screen.getByLabelText('Email address'),{target:{value:'buyer@example.test'}});
  fireEvent.change(screen.getByLabelText('Your question'),{target:{value:'Please call tomorrow.'}});
  fireEvent.click(screen.getByLabelText(/I agree to share/));
  fireEvent.click(screen.getByRole('button',{name:'Send enquiry'}));
  await waitFor(()=>expect(marketplaceApi).toHaveBeenCalledWith('/api/v1/marketplace/vendors/vendor-a/enquiries','POST',
   expect.objectContaining({requestType,productId:item?.kind==='product'?7:undefined,
    packageId:item?.kind==='package'?8:undefined,message:'Please call tomorrow.'})));
 });
